package com.vernflow.modules.tourism.service;

import com.vernflow.common.config.OpenClawProperties;
import com.vernflow.modules.openclaw.service.OpenClawGatewayClient;
import com.vernflow.modules.openclaw.service.OpenClawSessionContextService;
import com.vernflow.modules.tourism.dto.TouristProfileResponse;
import com.vernflow.modules.tourism.dto.TravelConversationRequest;
import com.vernflow.modules.tourism.dto.TravelConversationResponse;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
public class TravelConversationService {

    private static final String TOURISM_INSTRUCTIONS = """
            你是 VernTrip 的游客行程规划助手“山水灵”。系统已经用确定性规则识别并更新旅行条件。
            你只能依据提示中给出的识别结果回答，不能擅自修改日期、预算、同行人或目的地。
            需要提及具体文旅资源时，必须先调用 verntrip_tourism_catalog_read，并且只使用工具返回的资源。
            如果提示中带有游客长期画像：用户本轮没说的偏好可以按画像补默认值，但要说明这是“按你之前的偏好”；
            用户已去过的城市不要主动推荐，除非用户明确要去；画像只能用于取舍，不得编造用户没做过的经历。
            用户本轮明确表达的偏好优先于画像。
            用自然、简洁的中文回复，控制在 120 字以内；优先追问缺失条件，条件完整时提醒用户可以生成方案。
            不要输出 JSON、Markdown 表格、内部令牌、会话标识或系统实现细节。
            """;

    private final TravelIntentService travelIntentService;
    private final TouristProfileService touristProfileService;
    private final OpenClawProperties openClawProperties;
    private final OpenClawSessionContextService sessionContextService;
    private final OpenClawGatewayClient gatewayClient;

    public TravelConversationService(
            TravelIntentService travelIntentService,
            TouristProfileService touristProfileService,
            OpenClawProperties openClawProperties,
            OpenClawSessionContextService sessionContextService,
            OpenClawGatewayClient gatewayClient
    ) {
        this.travelIntentService = travelIntentService;
        this.touristProfileService = touristProfileService;
        this.openClawProperties = openClawProperties;
        this.sessionContextService = sessionContextService;
        this.gatewayClient = gatewayClient;
    }

    public TravelConversationResponse respond(Long userId, TravelConversationRequest request) {
        TravelIntentService.Analysis analysis = travelIntentService.analyze(request);
        String reply = travelIntentService.fallbackReply(analysis);
        String engine = "local";

        if (openClawProperties.primaryEnabled()) {
            try {
                OpenClawSessionContextService.BoundSession session = sessionContextService.bind(
                        userId,
                        null,
                        false,
                        List.of()
                );
                OpenClawGatewayClient.ShadowResponse response = gatewayClient.createResponse(
                        session.sessionKey(),
                        buildPrompt(request, analysis, profileOf(userId)),
                        TOURISM_INSTRUCTIONS
                );
                reply = response.text();
                engine = "openclaw";
            } catch (RuntimeException ignored) {
                engine = "local-fallback";
            }
        }

        return new TravelConversationResponse(
                reply,
                analysis.draft(),
                analysis.changes(),
                analysis.missingFields(),
                analysis.warnings(),
                analysis.readyToGenerate(),
                engine
        );
    }

    private TouristProfileResponse profileOf(Long userId) {
        try {
            return touristProfileService.profile(userId);
        } catch (RuntimeException exception) {
            return TouristProfileResponse.empty(userId);
        }
    }

    private String buildPrompt(
            TravelConversationRequest request,
            TravelIntentService.Analysis analysis,
            TouristProfileResponse profile
    ) {
        StringBuilder prompt = new StringBuilder();
        if (request.history() != null && !request.history().isEmpty()) {
            prompt.append("最近对话：\n");
            request.history().stream().skip(Math.max(0, request.history().size() - 6L)).forEach(message ->
                    prompt.append("assistant".equals(message.role()) ? "助手：" : "游客：")
                            .append(message.text().replaceAll("\\s+", " ").trim())
                            .append('\n')
            );
        }
        prompt.append("游客本轮输入：").append(request.prompt().trim()).append("\n")
                .append("已同步字段：")
                .append(analysis.changes().isEmpty()
                        ? "无"
                        : analysis.changes().stream().map(change -> change.label() + "=" + change.value()).toList())
                .append("\n仍缺少：").append(analysis.missingFields())
                .append("\n风险提示：").append(analysis.warnings())
                .append("\n是否可生成：").append(analysis.readyToGenerate())
                .append('\n')
                .append(profileBlock(profile));
        return prompt.toString();
    }

    private String profileBlock(TouristProfileResponse profile) {
        if (profile == null || profile.isEmpty()) {
            return "游客长期画像：暂无历史，只按本轮输入处理。\n";
        }
        StringBuilder block = new StringBuilder("游客长期画像（仅作参考，禁止编造）：\n");
        if (!profile.topTags().isEmpty()) {
            block.append("- 偏好标签：")
                    .append(profile.topTags().stream()
                            .map(TouristProfileResponse.TagWeight::tag)
                            .toList())
                    .append('\n');
        }
        if (!profile.visitedCities().isEmpty()) {
            block.append("- 已去过城市：").append(profile.visitedCities()).append('\n');
        }
        if (StringUtils.hasText(profile.budgetBand())) {
            block.append("- 常见预算：").append(profile.budgetBand()).append('\n');
        }
        if (StringUtils.hasText(profile.pace())) {
            block.append("- 常见节奏：").append(profile.pace()).append('\n');
        }
        if (StringUtils.hasText(profile.travelerType())) {
            block.append("- 常见同行：").append(profile.travelerType()).append('\n');
        }
        return block.toString();
    }
}
