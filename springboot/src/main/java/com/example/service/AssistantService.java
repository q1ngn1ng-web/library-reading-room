package com.example.service;

import cn.hutool.http.HttpRequest;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.example.dao.ChatRoomDao;
import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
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
import java.util.Map;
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
    private ChatRoomDao chatRoomDao;

    @Resource
    private ReservationDao reservationDao;

    @Resource
    private ReservationService reservationService;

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
        // 代约快捷解析：明示"约 X 楼 Y 号"的请求是确定性意图，正则直连、不过 LLM
        // （预约是核心资源操作，走 LLM 分类存在误判风险；模糊问法才交给模型）
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:帮我|我要|我想)?(?:预约|预订|约)一?下?\\s*(\\d{1,2})\\s*楼\\s*(\\d{1,3})\\s*号")
                .matcher(question);
        if (m.find()) {
            return reserveViaAssistant(userId, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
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
                + "格式：{\"intent\":\"QUERY_SEATS|QUERY_FEATURE|QUERY_QUIET|QUERY_NOTICE|RESERVE|RECOMMEND|UNKNOWN\","
                + "\"floor\":楼层号数字或null,\"feature\":\"WINDOW(靠窗)|AISLE(靠过道)|POWER(电源位)\"或null,\"number\":座位号数字或null,\"quiet\":true或null}。"
                + "规则：问某楼层有没有空座/位置→QUERY_SEATS；提到靠窗/过道/电源→QUERY_FEATURE；"
                + "提到身边没人/安静/人少→QUERY_QUIET；问公告/通知/闭馆时间→QUERY_NOTICE；"
                + "明确要求预约/帮我约某楼某号→RESERVE（floor 与 number 都解析出）；"
                + "要求预约但没说座位号→也标 RESERVE（number 为 null）；"
                + "要求推荐座位/想坐常坐的/要旁边和对面都没人的→RECOMMEND（要求旁边和对面都无人时 quiet=true）；其余→UNKNOWN。"
                + "示例：「3楼还有空座吗」→QUERY_SEATS floor=3；「帮我约 1 楼 5 号」→RESERVE floor=1 number=5；"
                + "「最近有什么公告」→QUERY_NOTICE。"
                + "楼层未提及则为null。不要输出 JSON 以外的任何文字。用户问题："
                + question;
        JSONObject body = JSONUtil.createObj()
                .set("model", model)
                .set("temperature", 0.1)
                // 推理型模型（deepseek-v4.1 等）会先消耗思考 token，上限需给足
                .set("max_tokens", Integer.parseInt(System.getenv().getOrDefault("LLM_MAX_TOKENS", "1000")))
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
                return seatListReply(floor, seatDao.findQuietSeats(floor, rowWidthOf(floor)));
            case "QUERY_NOTICE":
                return "最近公告：" + noticeService.findTop().stream()
                        .map(n -> "《" + n.getName() + "》" + n.getContent())
                        .collect(Collectors.joining("；"));
            case "RECOMMEND":
                return recommendSeats(userId, floor, Boolean.TRUE.equals(slots.get("quiet")));
            case "RESERVE": {
                Integer number = slots.getInt("number");
                if (floor == null || number == null) {
                    // 槽位不全：给候选并引导补座位号
                    List<Seat> candidates = floor == null ? null
                            : (notBlank(feature) ? seatDao.findByFeature(floor, feature)
                                                 : seatDao.findQuietSeats(floor, rowWidthOf(floor)));
                    if (candidates == null || candidates.isEmpty()) {
                        return floor == null ? "请告诉我楼层和座位号，例如“帮我约 1 楼 3 号”。"
                                             : floor + "层没有符合条件的空座，可以换个楼层或特征。";
                    }
                    String nums = candidates.stream().map(x -> String.valueOf(
                            x.getNumber() != null ? x.getNumber() : 0)).collect(Collectors.joining("、"));
                    return floor + "层符合条件的空座有：" + nums + " 号。回复“帮我约 " + floor + " 楼 X 号”即可完成预约。";
                }
                return reserveViaAssistant(userId, floor, number);
            }
            default:
                return "我可以帮你查座位：比如“3楼还有空座吗？”“有靠窗的位置吗？”“找个旁边没人的座位”，"
                        + "或问“最近有什么公告”。预约请到座位预约页操作。";
        }
    }

    /** 楼层排宽（拓扑规则参数），缺省 10 */
    private int rowWidthOf(Integer floor) {
        com.example.entity.ChatRoom room = chatRoomDao.selectByPrimaryKey(floor);
        return room == null || room.getRowWidth() == null || room.getRowWidth() <= 0
                ? 10 : room.getRowWidth();
    }

    /**
     * 座位推荐（assistant-v3）：LLM 出意图与槽位，验证循环与选择全部在代码中——
     * 候选队列逐个过规则（空闲 + 约束），失败换下一个；历史频次做个性化首推。
     */
    private String recommendSeats(Integer userId, Integer floor, boolean quiet) {
        int w = rowWidthOf(floor);
        List<Seat> pool;
        String basis;
        if (quiet) {
            pool = seatDao.findQuietSeats(floor, w);
            basis = "旁边和对面都没有人";
        } else {
            List<Seat> all = seatDao.findByRoomId(floor);
            pool = all == null ? null : all.stream()
                    .filter(x -> x.getStatus() != null && x.getStatus() == 0)
                    .collect(Collectors.toList());
            basis = "当前空闲";
        }
        if (pool == null || pool.isEmpty()) {
            return floor + "层暂时没有" + basis + "的座位，可以换个楼层"
                    + (quiet ? "或放宽“旁边和对面都无人”的要求" : "") + "再试。";
        }

        // 个性化首推：历史 COMPLETED 记录中最常坐的座位，若在候选池中则优先
        Seat favSeatTmp = null;
        Integer favCountTmp = null;
        try {
            List<Reservation> hist = reservationDao.findHistoryByUserId(userId);
            if (hist != null) {
                Map<Integer, Long> freq = hist.stream()
                        .filter(r -> r.getStatus() != null && r.getStatus() == 6 && r.getSeatId() != null)
                        .collect(Collectors.groupingBy(Reservation::getSeatId, Collectors.counting()));
                if (!freq.isEmpty()) {
                    var best = freq.entrySet().stream()
                            .max(java.util.Map.Entry.comparingByValue()).get();
                    favSeatTmp = pool.stream()
                            .filter(x -> x.getId() != null && x.getId().equals(best.getKey()))
                            .findFirst().orElse(null);
                    favCountTmp = best.getValue().intValue();
                }
            }
        } catch (Exception e) {
            log.warn("推荐读取历史失败（跳过个性化）: {}", e.getMessage());
        }
        final Seat favSeat = favSeatTmp;
        final Integer favCount = favCountTmp;
        if (favSeat != null) {
            return "根据你的预约历史，你最常坐 " + floor + " 楼 " + favSeat.getNumber()
                    + " 号（近" + favCount + " 次），它现在正好空闲"
                    + (quiet ? "，而且旁边和对面都没有人" : "") + "——推荐这个。其他可选："
                    + pool.stream().filter(x -> !x.getId().equals(favSeat.getId()))
                        .map(x -> String.valueOf(x.getNumber() != null ? x.getNumber() : 0))
                        .limit(6).collect(Collectors.joining("、")) + " 号。";
        }
        Seat top = pool.get(0);
        return "推荐 " + floor + " 楼 " + (top.getNumber() != null ? top.getNumber() : 0)
                + " 号座位（" + basis + "）。其他可选："
                + pool.stream().skip(1)
                    .map(x -> String.valueOf(x.getNumber() != null ? x.getNumber() : 0))
                    .limit(6).collect(Collectors.joining("、")) + " 号。";
    }

    /** 代约：复用既有预约服务（防超卖/单活跃预约/终态保证全继承）。默认时段=当前起 4 小时。 */
    private String reserveViaAssistant(Integer userId, Integer floor, int number) {
        // 已有活跃预约：业务约束，如实拒绝
        Reservation cur = reservationDao.findCurrentByUserId(userId);
        if (cur != null && (cur.getStatus() == ReservationStatus.CHECKED_IN.getCode()
                || cur.getStatus() == ReservationStatus.SUCCESS.getCode())) {
            return "你已有一个活跃预约（" + (cur.getStatus() == ReservationStatus.CHECKED_IN.getCode() ? "使用中" : "预约中")
                    + "）。一个用户同时只能持有一个活跃预约，可先在座位预约页取消或退座后再约。";
        }
        Seat target = seatDao.findByRoomIdAndNumber(floor, number);
        if (target == null) {
            return floor + "层不存在 " + number + " 号座位，请确认座位号。";
        }
        java.util.Date now = new java.util.Date();
        com.example.entity.Reservation r = new com.example.entity.Reservation();
        r.setUserId(userId);
        r.setSeatId(target.getId());
        r.setStartTime(now);
        r.setEndTime(new java.util.Date(now.getTime() + 4 * 3600_000L));
        com.example.common.Result result = reservationService.reserve(r);
        if (result.getCode() != null && "0".equals(result.getCode())) {
            return "已为你预约 " + floor + " 楼 " + number + " 号座位，请在 "
                    + "30 分钟内到馆签到，超时系统将自动释放。";
        }
        return result.getMsg() != null ? result.getMsg() : "预约未成功，请稍后再试或到座位预约页操作。";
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
