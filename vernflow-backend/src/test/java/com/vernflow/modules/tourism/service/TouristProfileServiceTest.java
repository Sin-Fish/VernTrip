package com.vernflow.modules.tourism.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vernflow.modules.tourism.domain.TourismResource;
import com.vernflow.modules.tourism.domain.TravelPlan;
import com.vernflow.modules.tourism.domain.TravelPlanItem;
import com.vernflow.modules.tourism.domain.TravelPreference;
import com.vernflow.modules.tourism.domain.TripRequest;
import com.vernflow.modules.tourism.dto.TouristProfileResponse;
import com.vernflow.modules.tourism.repository.TravelPlanItemRepository;
import com.vernflow.modules.tourism.repository.TravelPlanRepository;
import com.vernflow.modules.tourism.repository.TravelPreferenceRepository;
import com.vernflow.modules.tourism.repository.TripRequestRepository;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TouristProfileServiceTest {

    private final TravelPreferenceRepository preferenceRepository = mock(TravelPreferenceRepository.class);
    private final TravelPlanRepository planRepository = mock(TravelPlanRepository.class);
    private final TravelPlanItemRepository planItemRepository = mock(TravelPlanItemRepository.class);
    private final TripRequestRepository requestRepository = mock(TripRequestRepository.class);

    private final TouristProfileService service = new TouristProfileService(
            preferenceRepository,
            planRepository,
            planItemRepository,
            requestRepository,
            new ObjectMapper()
    );

    @Test
    void shouldReturnEmptyProfileWhenUserHasNoHistory() {
        when(preferenceRepository.findById(7L)).thenReturn(Optional.empty());
        when(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(anyLong(), any()))
                .thenReturn(List.of());

        TouristProfileResponse profile = service.profile(7L);

        assertThat(profile.isEmpty()).isTrue();
        assertThat(profile.summary()).isEmpty();
        assertThat(profile.planCount()).isZero();
    }

    @Test
    void shouldDeriveWeightedTagsAndVisitedCitiesFromSavedPlans() {
        TravelPlan plan = TravelPlan.create(7L, 11L, null, 1, "杭州两日", "摘要", 92,
                BigDecimal.valueOf(2400), "openclaw");
        plan.markSaved();
        ReflectionTestUtils.setField(plan, "id", 1L);

        TripRequest request = TripRequest.create(7L, "杭州", "上海", LocalDate.now(), 2,
                "亲子出行", BigDecimal.valueOf(3000), "舒缓慢游", "[]", "");
        ReflectionTestUtils.setField(request, "id", 11L);

        when(preferenceRepository.findById(7L)).thenReturn(Optional.of(
                new TravelPreference(7L, "[\"非遗\",\"美食\"]", "[\"苏州\"]")));
        when(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(7L, TravelPlan.Status.SAVED))
                .thenReturn(List.of(plan));
        when(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(7L, TravelPlan.Status.ADOPTED))
                .thenReturn(List.of());
        when(requestRepository.findById(11L)).thenReturn(Optional.of(request));
        TravelPlanItem firstVisit = item(1L, "非遗体验");
        TravelPlanItem secondVisit = item(2L, "非遗体验");
        TravelPlanItem localFood = item(3L, "本地美食");
        when(planItemRepository.findAllByPlanIdOrderByDayNumberAscSequenceNoAsc(1L))
                .thenReturn(List.of(firstVisit, secondVisit, localFood));

        TouristProfileResponse profile = service.profile(7L);

        assertThat(profile.interests()).containsExactly("非遗", "美食");
        assertThat(profile.visitedCities()).contains("苏州", "杭州");
        assertThat(profile.visitedResourceIds()).containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(profile.planCount()).isEqualTo(1);
        assertThat(profile.topTags()).hasSize(2);
        assertThat(profile.topTags().getFirst().tag()).isEqualTo("非遗体验");
        assertThat(profile.topTags().getFirst().hits()).isEqualTo(2);
        assertThat(profile.topTags().getFirst().weight()).isEqualTo(1.6);
        assertThat(profile.budgetBand()).isEqualTo("舒适型");
        assertThat(profile.pace()).isEqualTo("舒缓慢游");
        assertThat(profile.travelerType()).isEqualTo("亲子出行");
        assertThat(profile.summary()).contains("偏好非遗体验");
        assertThat(profile.summary()).contains("已去过");
    }

    @Test
    void shouldIgnoreWeakTagsBelowThreshold() {
        TravelPlan plan = TravelPlan.create(7L, 11L, null, 1, "杭州一日", "摘要", 90,
                BigDecimal.valueOf(800), "local");
        plan.markSaved();
        ReflectionTestUtils.setField(plan, "id", 2L);
        ReflectionTestUtils.setField(plan, "updatedAt", java.time.LocalDateTime.now().minusDays(400));

        when(preferenceRepository.findById(7L)).thenReturn(Optional.empty());
        when(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(7L, TravelPlan.Status.SAVED))
                .thenReturn(List.of(plan));
        when(planRepository.findAllByUserIdAndStatusOrderByUpdatedAtDesc(7L, TravelPlan.Status.ADOPTED))
                .thenReturn(List.of());
        when(requestRepository.findById(11L)).thenReturn(Optional.empty());
        TravelPlanItem weakItem = item(4L, "自然风景");
        when(planItemRepository.findAllByPlanIdOrderByDayNumberAscSequenceNoAsc(2L))
                .thenReturn(List.of(weakItem));

        TouristProfileResponse profile = service.profile(7L);

        // 0.8 × 0.4 = 0.32，低于阈值，不进入画像标签
        assertThat(profile.topTags()).isEmpty();
        assertThat(profile.summary()).doesNotContain("偏好");
    }

    private TravelPlanItem item(Long resourceId, String tag) {
        TourismResource resource = mock(TourismResource.class);
        when(resource.getId()).thenReturn(resourceId);
        when(resource.getName()).thenReturn("资源" + resourceId);
        when(resource.getSourceName()).thenReturn("测试资源库");
        return TravelPlanItem.create(1L, resource, 1, 1, "09:30", "上午", "说明", tag, BigDecimal.ZERO);
    }
}
