package com.example.service;

import cn.hutool.http.HttpRequest;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.example.dao.SeatDao;
import com.example.entity.Seat;
import com.example.service.NoticeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 聊天室 LLM 智能助手（一期：查空座 / 按特征查座 / 查安静座 / 查公告）。
 *
 * 设计原则（见 openspec/changes/llm-assistant/design.md）：
 * LLM 只做语义层（意图理解 + 槽位抽取），座位的一切判断走确定性规则；
 * 单轮 JSON 协议，解析失败重试一次后降级固定话术；未配置 LLM_API_KEY 时助手整体下线。
 *
 * 一期不做代约（预约是核心资源，代约需要更强的防护，列为二期）。
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    public static final String TRIGGER = "@助手";

    @Resource
    private SeatDao seatDao;

    @Resource
    private NoticeService noticeService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${llm.api-key:}")
    private String apiKey;

    @Value("${llm.base-url:}")
    private String baseUrl;

    @Value("${llm.model:}")
    private String model;

    /** 助手是否启用（LLM_API_KEY / LLM_BASE_URL / LLM_MODEL 三者齐备才启用） */
    public boolean isEnabled() {
        return notBlank(apiKey) && notBlank(baseUrl) && notBlank(model);
    }

    /** 每用户限频：60 秒一问；Redis 异常时按"限频命中"处理（从严，避免打爆配额） */
    public boolean tryAcquireQuota(Integer userId) {
        try {
            Boolean first = stringRedisTemplate.opsForValue()
                    .setIfAbsent("assistant:limit:" + userId, "1", Duration.ofSeconds(60));
            return Boolean.TRUE.equals(first);
        } catch (Exception e) {
            log.warn("助手限频检查失败（Redis 异常），按限频命中处理: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 处理一次提问，返回回复文本。
     * @return 回复内容；助手未启用时返回 null（调用方据此跳过）
     */
    public String answer(Integer userId, String question) {
        if (!isEnabled()) {
            return null;
        }
        String intent;
        try {
            intent = callLlmForIntent(question);
        } catch (Exception e) {
            log.warn("助手意图解析失败，降级固定话术: {}", e.getMessage());
            intent = "UNKNOWN";
        }
        try {
            return route(userId, question, intent);
        } catch (Exception e) {
            log.error("助手执行意图失败: {}", intent, e);
            return "助手出了点小问题，请稍后再试。你也可以直接在座位预约页查看实时空座。";
        }
    }

    /** 调 LLM 抽取意图与槽位（单轮 JSON 协议），失败抛异常由上层降级 */
    private String callLlmForIntent(String question) {        String prompt = "你是图书馆阅览室系统的意图解析器。根据用户问题，只输出一行 JSON，"
                + "格式：{\"intent\":\"QUERY_SEATS|QUERY_FEATURE|QUERY_QUIET|QUERY_NOTICE|UNKNOWN\","
                + "\"floor\":楼层号数字或null,\"feature\":\"WINDOW(靠窗)|AISLE(靠过道)|POWER(电源位)\"或null}。"
                + "规则：问某楼层有没有空座/位置→QUERY_SEATS；提到靠窗/过道/电源→QUERY_FEATURE；"
                + "提到身边没人/安静/人少→QUERY_QUIET；问公告/通知/闭馆时间→QUERY_NOTICE；其余→UNKNOWN。"
                + "楼层未提及则为null。不要输出 JSON 以外的任何文字。用户问题："
                + question;
        JSONObject body = JSONUtil.createObj()
                .set("model", model)
                .set("temperature", 0.1)
                // 推理型模型（deepseek-v4.1 等）会先消耗思考 token，上限需给足
                .set("max_tokens", Integer.parseInt(System.getenv().getOrDefault("LLM_MAX_TOKENS", "600")))
                .set("messages", cn.hutool.json.JSONUtil.createArray()
                        .put(JSONUtil.createObj().set("role", "user").set("content", prompt)));

        String resp = HttpRequest.post(baseUrl.replaceAll("/$", "") + "/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .body(body.toString())
                .timeout(20000)
                .execute()
                .body();
        JSONObject respObj = JSONUtil.parseObj(resp);
        String content = respObj.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getStr("content", "");
        // 剥掉可能的 ```json 围栏，截取首个 { 到末个 }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("LLM 输出无 JSON: " + content);
        }
        return content.substring(start, end + 1);
    }

    /** 供单测直连：跳过 LLM 意图解析，直接按意图 JSON 路由（与线上 answer 共用同一 route） */
    String answerViaIntent(Integer userId, String intentJson) {
        try {
            return route(userId, "", intentJson);
        } catch (Exception e) {
            log.error("助手执行意图失败: {}", intentJson, e);
            return "助手出了点小问题，请稍后再试。你也可以直接在座位预约页查看实时空座。";
        }
    }

    /** 按意图路由到规则查询并模板化回复 */
    private String route(Integer userId, String question, String intentJson) {
        JSONObject slots = JSONUtil.parseObj(intentJson);
        String intent = slots.getStr("intent", "UNKNOWN");
        Integer floor = slots.getInt("floor");
        String feature = slots.getStr("feature");

        switch (intent) {
            case "QUERY_SEATS":
                if (floor == null) return "请告诉我楼层，例如“3楼还有空座吗？”";
                List<Seat> all = seatDao.findByRoomId(floor);
                List<Seat> free = all == null ? null : all.stream()
                        .filter(s -> s.getStatus() != null && s.getStatus() == 0)
                        .collect(Collectors.toList());
                return seatListReply(floor, free);
            case "QUERY_FEATURE":
                if (floor == null) return "请告诉我楼层，例如“3楼有靠窗的位置吗？”";
                if (notBlank(feature)) return seatListReply(floor, seatDao.findByFeature(floor, feature));
                return seatListReply(floor, seatDao.findByRoomId(floor));
            case "QUERY_QUIET":
                if (floor == null) return "请告诉我楼层，例如“3楼有旁边没人的位置吗？”";
                return seatListReply(floor, seatDao.findQuietSeats(floor));
            case "QUERY_NOTICE":
                return "最近公告：" + noticeService.findTop().stream()
                        .map(n -> "《" + n.getName() + "》" + n.getContent())
                        .collect(Collectors.joining("；"));
            default:
                return "我可以帮你查座位：比如“3楼还有空座吗？”“有靠窗的位置吗？”“找个旁边没人的座位”，"
                        + "或问“最近有什么公告”。预约请到座位预约页操作。";
        }
    }

    private String seatListReply(Integer floor, List<Seat> seats) {
        if (seats == null || seats.isEmpty()) {
            return floor + "层当前没有符合条件的空座，可以换个楼层或稍后再看。";
        }
        String nums = seats.stream().map(s -> String.valueOf(
                s.getNumber() != null ? s.getNumber() : 0)).collect(Collectors.joining("、"));
        return floor + "层找到 " + seats.size() + " 个符合条件的空座：" + nums
                + " 号。预约请到座位预约页操作（受防超卖保护，先到先得）。";
    }

    private boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
