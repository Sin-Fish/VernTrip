package com.vernflow.modules.tourism.dto;

import java.util.List;

/**
 * 游客画像：显式偏好 + 历史方案推导出的偏好标签。
 * 只包含聚合信息，不包含任何可直接识别个人的内容。
 */
public record TouristProfileResponse(
        Long userId,
        List<String> interests,
        List<String> visitedCities,
        List<Long> visitedResourceIds,
        List<TagWeight> topTags,
        String budgetBand,
        String pace,
        String travelerType,
        int planCount,
        String summary
) {

    public record TagWeight(
            String tag,
            double weight,
            int hits
    ) {
    }

    public static TouristProfileResponse empty(Long userId) {
        return new TouristProfileResponse(userId, List.of(), List.of(), List.of(), List.of(),
                "", "", "", 0, "");
    }

    public boolean isEmpty() {
        return topTags.isEmpty() && visitedCities.isEmpty() && interests.isEmpty();
    }
}
