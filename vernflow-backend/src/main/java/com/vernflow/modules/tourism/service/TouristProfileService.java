package com.vernflow.modules.tourism.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vernflow.modules.tourism.domain.TravelPlan;
import com.vernflow.modules.tourism.domain.TravelPlanItem;
import com.vernflow.modules.tourism.domain.TravelPreference;
import com.vernflow.modules.tourism.domain.TripRequest;
import com.vernflow.modules.tourism.dto.TouristProfileResponse;
import com.vernflow.modules.tourism.repository.TravelPlanItemRepository;
import com.vernflow.modules.tourism.repository.TravelPlanRepository;
import com.vernflow.modules.tourism.repository.TravelPreferenceRepository;
import com.vernflow.modules.tourism.repository.TripRequestRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 游客画像：把“显式偏好”和“历史方案里的真实选择”聚合成一份可解释的画像。
 *
 * <p>不新增埋点、不改数据库结构：
 * <ul>
 *   <li>显式偏好来自旅行偏好表（用户主动填写）；</li>
 *   <li>偏好标签来自用户保存/采用过的方案节点，按方案状态与时间衰减加权；</li>
 *   <li>只输出聚合标签，不输出任何可识别个人的信息。</li>
 * </ul>
 */
@Service
public class TouristProfileService {

    private static final int HISTORY_PLAN_LIMIT = 12;
    private static final int TOP_TAG_LIMIT = 4;
    private static final int VISITED_CITY_LIMIT = 6;
    private static final double STRONG_ADOPTED_WEIGHT = 1.0;
    private static final double SAVED_WEIGHT = 0.8;
    private static final int VISITED_RESOURCE_LIMIT = 80;

    private final TravelPreferenceRepository preferenceRepository;
    private final TravelPlanRepository planRepository;
    private final TravelPlanItemRepository planItemRepository;
    private final TripRequestRepository requestRepository;
    private final ObjectMapper objectMapper;

    public TouristProfileService(
            TravelPreferenceRepository preferenceRepository,
            TravelPlanRepository planRepository,
            TravelPlanItemRepository planItemRepository,
            TripRequestRepository requestRepository,
            ObjectMapper objectMapper
    ) {
        this.preferenceRepository = preferenceRepository;
        this.planRepository = planRepository;
        this.planItemRepository = planItemRepository;
        this.requestRepository = requestRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public TouristProfileResponse profile(Long userId) {
        if (userId == null) {
            return TouristProfileResponse.empty(null);
        }
        Optional<TravelPreference> saved = preferenceRepository.findById(userId);
        List<String> explicitInterests = saved
                .map(preference -> readList(preference.getInterestsJson()))
                .orElseGet(List::of);

        List<TravelPlan> plans = recentPlans(userId);
        Map<Long, TripRequest> requests = requestsOf(plans);
        List<String> visitedCities = visitedCities(userId, saved, requests);
        History history = history(plans);
        List<TouristProfileResponse.TagWeight> topTags = history.tags();
        String budgetBand = budgetBand(plans, requests);
        String pace = mostFrequent(requests.values().stream().map(TripRequest::getPace).toList());
        String travelerType = mostFrequent(requests.values().stream().map(TripRequest::getTravelerType).toList());

        TouristProfileResponse profile = new TouristProfileResponse(
                userId,
                explicitInterests,
                visitedCities,
                visitedResourceIds(history),
                topTags,
                budgetBand,
                pace,
                travelerType,
                plans.size(),
                ""
        );
        return new TouristProfileResponse(
                profile.userId(),
                profile.interests(),
                profile.visitedCities(),
                profile.visitedResourceIds(),
                profile.topTags(),
                profile.budgetBand(),
                profile.pace(),
                profile.travelerType(),
                profile.planCount(),
                summarise(profile)
        );
    }

    /** 供行程编排 prompt 使用的单行画像摘要；没有历史时返回空字符串。 */
    @Transactional(readOnly = true)
    public String summary(Long userId) {
        return profile(userId).summary();
    }

    /** 画像 Top 标签（按权重降序），推荐排序使用。 */
    public List<String> preferredTags(Long userId) {
        return profile(userId).topTags().stream()
                .map(TouristProfileResponse.TagWeight::tag)
                .toList();
    }

    private List<TravelPlan> recentPlans(Long userId) {
        List<TravelPlan> plans = new ArrayList<>();
        plans.addAll(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(userId, TravelPlan.Status.SAVED));
        plans.addAll(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(userId, TravelPlan.Status.ADOPTED));
        return plans.stream()
                .sorted(Comparator.comparing(TravelPlan::getUpdatedAt).reversed())
                .limit(HISTORY_PLAN_LIMIT)
                .toList();
    }

    private Map<Long, TripRequest> requestsOf(List<TravelPlan> plans) {
        return plans.stream()
                .map(TravelPlan::getTripRequestId)
                .filter(Objects::nonNull)
                .distinct()
                .map(requestRepository::findById)
                .flatMap(Optional::stream)
                .collect(Collectors.toMap(TripRequest::getId, Function.identity(), (left, right) -> left));
    }

    private List<String> visitedCities(Long userId, Optional<TravelPreference> saved, Map<Long, TripRequest> requests) {        Set<String> cities = new LinkedHashSet<>();
        saved.ifPresent(preference -> cities.addAll(readList(preference.getVisitedCitiesJson())));
        requests.values().stream()
                .map(TripRequest::getDestination)
                .filter(StringUtils::hasText)
                .map(String::trim)
                .sorted()
                .forEach(cities::add);
        return cities.stream().limit(VISITED_CITY_LIMIT).toList();
    }

    private History history(List<TravelPlan> plans) {
        Map<String, Double> weights = new LinkedHashMap<>();
        Map<String, Integer> hits = new LinkedHashMap<>();
        Set<Long> resourceIds = new LinkedHashSet<>();
        for (TravelPlan plan : plans) {
            double factor = planFactor(plan);
            for (TravelPlanItem item : planItemRepository
                    .findAllByPlanIdOrderByDayNumberAscSequenceNoAsc(plan.getId())) {
                if (item.getResourceId() != null) {
                    resourceIds.add(item.getResourceId());
                }
                String tag = item.getTag() == null ? "" : item.getTag().trim();
                if (tag.isEmpty()) {
                    continue;
                }
                weights.merge(tag, factor, Double::sum);
                hits.merge(tag, 1, Integer::sum);
            }
        }
        List<TouristProfileResponse.TagWeight> tags = weights.entrySet().stream()
                .filter(entry -> entry.getValue() >= 0.5)
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(TOP_TAG_LIMIT)
                .map(entry -> new TouristProfileResponse.TagWeight(
                        entry.getKey(),
                        BigDecimal.valueOf(entry.getValue()).setScale(2, RoundingMode.HALF_UP).doubleValue(),
                        hits.getOrDefault(entry.getKey(), 0)))
                .toList();
        return new History(tags, resourceIds.stream().limit(VISITED_RESOURCE_LIMIT).toList());
    }

    /** 精确到资源的历史访问，用于“这个地方你去过”，避免整座城市被一刀切。 */
    private List<Long> visitedResourceIds(History history) {
        return history.visitedResourceIds();
    }

    private double planFactor(TravelPlan plan) {
        double statusWeight = plan.getStatus() == TravelPlan.Status.ADOPTED
                ? STRONG_ADOPTED_WEIGHT
                : SAVED_WEIGHT;
        return statusWeight * recencyDecay(plan.getUpdatedAt());
    }

    /** 行为权重随时间衰减：三个月内 1.0，半年内 0.7，更早 0.4。 */
    private double recencyDecay(LocalDateTime updatedAt) {
        if (updatedAt == null) {
            return 0.4;
        }
        long days = ChronoUnit.DAYS.between(updatedAt, LocalDateTime.now());
        if (days <= 90) {
            return 1.0;
        }
        if (days <= 180) {
            return 0.7;
        }
        return 0.4;
    }

    private String budgetBand(List<TravelPlan> plans, Map<Long, TripRequest> requests) {
        BigDecimal total = BigDecimal.ZERO;
        int totalDays = 0;
        for (TravelPlan plan : plans) {
            TripRequest request = requests.get(plan.getTripRequestId());
            if (request == null || request.getDays() <= 0 || plan.getEstimatedBudget() == null) {
                continue;
            }
            total = total.add(plan.getEstimatedBudget());
            totalDays += request.getDays();
        }
        if (totalDays == 0) {
            return "";
        }
        BigDecimal perDay = total.divide(BigDecimal.valueOf(totalDays), 0, RoundingMode.HALF_UP);
        if (perDay.compareTo(BigDecimal.valueOf(600)) <= 0) {
            return "经济型";
        }
        if (perDay.compareTo(BigDecimal.valueOf(1200)) <= 0) {
            return "舒适型";
        }
        return "品质型";
    }

    private String mostFrequent(List<String> values) {
        return values.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .collect(Collectors.groupingBy(Function.identity(), LinkedHashMap::new, Collectors.counting()))
                .entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("");
    }

    private String summarise(TouristProfileResponse profile) {        List<String> parts = new ArrayList<>();
        if (!profile.topTags().isEmpty()) {
            parts.add("偏好" + profile.topTags().stream()
                    .map(TouristProfileResponse.TagWeight::tag)
                    .limit(3)
                    .collect(Collectors.joining("、")));
        } else if (!profile.interests().isEmpty()) {
            parts.add("偏好" + profile.interests().stream().limit(3).collect(Collectors.joining("、")));
        }
        if (!profile.visitedCities().isEmpty()) {
            parts.add("已去过" + profile.visitedCities().stream().limit(3).collect(Collectors.joining("、")));
        }
        if (StringUtils.hasText(profile.budgetBand())) {
            parts.add("常选" + profile.budgetBand() + "预算");
        }
        if (StringUtils.hasText(profile.pace())) {
            parts.add("节奏" + profile.pace());
        }
        if (StringUtils.hasText(profile.travelerType())) {
            parts.add("多为" + profile.travelerType());
        }
        return String.join("；", parts);
    }

    private record History(
            List<TouristProfileResponse.TagWeight> tags,
            List<Long> visitedResourceIds
    ) {
    }

    private List<String> readList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() { }).stream()
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .distinct()
                    .toList();
        } catch (JsonProcessingException exception) {
            return List.of();
        }
    }
}
