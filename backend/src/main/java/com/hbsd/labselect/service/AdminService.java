package com.hbsd.labselect.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hbsd.labselect.common.BizException;
import com.hbsd.labselect.common.UserContext;
import com.hbsd.labselect.dto.PhaseWindowReq;
import com.hbsd.labselect.dto.StudentSaveReq;
import com.hbsd.labselect.dto.TutorSaveReq;
import com.hbsd.labselect.entity.Lab;
import com.hbsd.labselect.entity.SelectionPhase;
import com.hbsd.labselect.entity.Tutor;
import com.hbsd.labselect.entity.User;
import com.hbsd.labselect.mapper.LabMapper;
import com.hbsd.labselect.mapper.SelectionPhaseMapper;
import com.hbsd.labselect.mapper.TutorMapper;
import com.hbsd.labselect.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 学院/系统管理员端：阶段时间轴、轮次流转、导师与实训室维护、全局看板、结果导出。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    /** 学生账号初始密码，与演示账号、导师账号保持同一口径。 */
    private static final String DEFAULT_STUDENT_PASSWORD = "123456";

    private final JdbcTemplate jdbc;
    private final UserMapper userMapper;
    private final TutorMapper tutorMapper;
    private final LabMapper labMapper;
    private final SelectionPhaseMapper phaseMapper;
    private final PasswordEncoder passwordEncoder;
    private final PhaseService phaseService;
    private final AdjustService adjustService;
    private final OfferService offerService;

    public Map<String, Object> overview() {
        int round = phaseService.currentRound();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("phase", phaseService.now());
        map.put("round", round);
        // 拟录取 / 递补 / 淘汰 按全流程累计统计：名额与面试记录都是跨轮的，
        // 只统计当前轮会出现「导师端显示递补 1、看板显示递补 0」这种前后矛盾。
        map.put("stats", jdbc.queryForMap("""
                SELECT (SELECT COUNT(*) FROM users WHERE role = 'STUDENT' AND status = 1)         AS studentCount,
                       (SELECT COUNT(DISTINCT student_id) FROM applications)                       AS submittedCount,
                       (SELECT COUNT(DISTINCT student_id) FROM applications
                         WHERE final_tutor_id IS NOT NULL)                                        AS matchedCount,
                       (SELECT COUNT(DISTINCT student_id) FROM applications WHERE round_no = ?)    AS roundSubmittedCount,
                       (SELECT COUNT(DISTINCT student_id) FROM applications
                         WHERE round_no = ? AND final_tutor_id IS NOT NULL)                       AS roundMatchedCount,
                       (SELECT COALESCE(SUM(quota), 0) FROM tutors WHERE status = 1)               AS totalQuota,
                       (SELECT COALESCE(SUM(remaining_quota), 0) FROM tutors WHERE status = 1)     AS remainingQuota,
                       (SELECT COUNT(*) FROM interview_results
                         WHERE offer_status = 1 AND confirm_status IN (0, 1))                      AS offerCount,
                       (SELECT COUNT(*) FROM interview_results
                         WHERE offer_status = 1 AND confirm_status = 1)                            AS confirmedCount,
                       (SELECT COUNT(*) FROM interview_results WHERE offer_status = 2)             AS reserveCount,
                       (SELECT COUNT(*) FROM interview_results WHERE offer_status = 3)             AS rejectedCount,
                       (SELECT COUNT(*) FROM tutors WHERE status = 1)                              AS tutorCount,
                       (SELECT COUNT(*) FROM labs WHERE status = 1)                                AS labCount
                """, round, round));
        map.put("labs", labProgress());
        map.put("recentMatches", jdbc.queryForList("""
                SELECT u.name AS studentName, tu.name AS tutorName, l.name AS labName,
                       a.round_no AS roundNo, a.updated_at AS matchedAt
                  FROM applications a
                  JOIN users u   ON u.id = a.student_id
                  JOIN tutors t  ON t.id = a.final_tutor_id
                  JOIN users tu  ON tu.id = t.user_id
                  JOIN labs l    ON l.id = t.lab_id
                 WHERE a.final_tutor_id IS NOT NULL
                 ORDER BY a.updated_at DESC LIMIT 8
                """));
        return map;
    }

    public List<Map<String, Object>> labProgress() {
        int round = phaseService.currentRound();
        return jdbc.queryForList("""
                SELECT l.id AS labId, l.name AS labName, l.location,
                       COUNT(t.id)                            AS tutorCount,
                       COALESCE(SUM(t.quota), 0)              AS totalQuota,
                       COALESCE(SUM(t.remaining_quota), 0)    AS remainingQuota,
                       COALESCE(SUM(t.quota - t.remaining_quota), 0) AS lockedQuota,
                       (SELECT COUNT(DISTINCT a.student_id) FROM applications a
                          JOIN tutors t2 ON t2.lab_id = l.id
                         WHERE a.round_no = ?
                           AND (a.tutor_1_id = t2.id OR a.tutor_2_id = t2.id OR a.tutor_3_id = t2.id)) AS applicantCount
                  FROM labs l
                  LEFT JOIN tutors t ON t.lab_id = l.id AND t.status = 1
                 WHERE l.status = 1
                 GROUP BY l.id, l.name, l.location
                 ORDER BY l.id
                """, round);
    }

    /* ---------------- 阶段与轮次 ---------------- */

    public List<Map<String, Object>> phases() {
        return phaseService.list().stream().map(phaseService::phaseMap).toList();
    }

    @Transactional
    public void updatePhase(Long id, PhaseWindowReq req) {
        SelectionPhase phase = phaseMapper.selectById(id);
        if (phase == null) {
            throw new BizException("阶段不存在");
        }
        if (req.startAt() == null || req.endAt() == null) {
            throw new BizException("请填写完整的起止时间");
        }
        if (!req.endAt().isAfter(req.startAt())) {
            throw new BizException("结束时间必须晚于开始时间");
        }
        LocalDateTime oldStart = phase.getStartAt();
        LocalDateTime oldEnd = phase.getEndAt();
        phase.setStartAt(req.startAt());
        phase.setEndAt(req.endAt());
        phaseMapper.updateById(phase);
        syncBatch(phase, oldStart, oldEnd);
        refreshStatuses();
    }

    /** 立即进入：把窗口整体平移到当前时间，保留原时长（演示与紧急调整用）。 */
    @Transactional
    public void jumpPhase(Long id) {
        SelectionPhase phase = phaseMapper.selectById(id);
        if (phase == null) {
            throw new BizException("阶段不存在");
        }
        Duration duration = Duration.between(phase.getStartAt(), phase.getEndAt());
        if (duration.isNegative() || duration.isZero()) {
            duration = Duration.ofDays(1);
        }
        LocalDateTime now = LocalDateTime.now().withNano(0);
        LocalDateTime oldStart = phase.getStartAt();
        LocalDateTime oldEnd = phase.getEndAt();
        phase.setStartAt(now);
        phase.setEndAt(now.plus(duration));
        phaseMapper.updateById(phase);
        syncBatch(phase, oldStart, oldEnd);
        if (phase.getRoundNo() != null) {
            phaseService.setCurrentRound(phase.getRoundNo());
        }
        refreshStatuses();
        // 进入新一轮前先收口已结束轮次的递补（同 setRound）
        offerService.reconcileClosedRounds();
    }

    /** 立即结束：把结束时间拉到当前，用于提前关闭阶段。 */
    @Transactional
    public void closePhase(Long id) {
        SelectionPhase phase = phaseMapper.selectById(id);
        if (phase == null) {
            throw new BizException("阶段不存在");
        }
        LocalDateTime now = LocalDateTime.now().withNano(0);
        if (!now.isAfter(phase.getStartAt())) {
            now = phase.getStartAt().plusMinutes(1);
        }
        LocalDateTime oldStart = phase.getStartAt();
        LocalDateTime oldEnd = phase.getEndAt();
        phase.setEndAt(now);
        phaseMapper.updateById(phase);
        syncBatch(phase, oldStart, oldEnd);
        refreshStatuses();
        // 手动结束确认阶段等同于窗口到期：立即按顺位把剩余递补转正
        offerService.reconcileClosedRounds();
    }

    /* ---------------- 补录批次与三段的时间联动 ---------------- */

    private static final String BATCH_CODE = "SUPPLEMENT";
    private static final List<String> ROUND_CHILD_CODES = List.of("INTERVIEW", "CONFIRM");

    /**
     * 维持「批次窗口包住三段」的不变式：
     * 改录取批次 → 该轮面试与确认按原时间比例缩放；改这两段 → 录取窗口自动扩展以包住新范围。
     */
    private void syncBatch(SelectionPhase phase, LocalDateTime oldStart, LocalDateTime oldEnd) {
        if (phase.getRoundNo() == null || oldStart == null || oldEnd == null) {
            return;
        }
        if (BATCH_CODE.equals(phase.getCode())) {
            rescaleChildren(phase.getRoundNo(), oldStart, oldEnd, phase.getStartAt(), phase.getEndAt());
        } else if (ROUND_CHILD_CODES.contains(phase.getCode())) {
            expandBatch(phase.getRoundNo());
        }
    }

    private List<SelectionPhase> roundChildren(Integer round) {
        return phaseMapper.selectList(new QueryWrapper<SelectionPhase>()
                .eq("round_no", round)
                .in("code", ROUND_CHILD_CODES)
                .orderByAsc("seq"));
    }

    private void rescaleChildren(Integer round, LocalDateTime oldStart, LocalDateTime oldEnd,
                                 LocalDateTime newStart, LocalDateTime newEnd) {
        long oldSpan = Duration.between(oldStart, oldEnd).getSeconds();
        long newSpan = Duration.between(newStart, newEnd).getSeconds();
        if (oldSpan <= 0 || newSpan <= 0) {
            return;
        }
        for (SelectionPhase child : roundChildren(round)) {
            long offsetStart = Duration.between(oldStart, child.getStartAt()).getSeconds();
            long offsetEnd = Duration.between(oldStart, child.getEndAt()).getSeconds();
            LocalDateTime start = newStart.plusSeconds(
                    Math.max(0, Math.min(newSpan, Math.round(offsetStart * (double) newSpan / oldSpan))));
            LocalDateTime end = newStart.plusSeconds(
                    Math.max(0, Math.min(newSpan, Math.round(offsetEnd * (double) newSpan / oldSpan))));
            if (!end.isAfter(start)) {
                end = start.plusMinutes(1);
            }
            if (end.isAfter(newEnd)) {
                end = newEnd;
                if (!end.isAfter(start)) {
                    start = end.minusMinutes(1);
                }
            }
            child.setStartAt(start);
            child.setEndAt(end);
            phaseMapper.updateById(child);
        }
    }

    private void expandBatch(Integer round) {
        List<SelectionPhase> children = roundChildren(round);
        if (children.isEmpty()) {
            return;
        }
        LocalDateTime start = children.stream().map(SelectionPhase::getStartAt).min(LocalDateTime::compareTo).orElse(null);
        LocalDateTime end = children.stream().map(SelectionPhase::getEndAt).max(LocalDateTime::compareTo).orElse(null);
        if (start == null || end == null) {
            return;
        }
        SelectionPhase batch = phaseMapper.selectOne(new QueryWrapper<SelectionPhase>()
                .eq("code", BATCH_CODE).eq("round_no", round));
        if (batch == null) {
            return;
        }
        boolean changed = false;
        if (batch.getStartAt().isAfter(start)) {
            batch.setStartAt(start);
            changed = true;
        }
        if (batch.getEndAt().isBefore(end)) {
            batch.setEndAt(end);
            changed = true;
        }
        if (changed) {
            phaseMapper.updateById(batch);
        }
    }

    public void setRound(Integer round) {
        if (round == null || round < 1 || round > 3) {
            throw new BizException("轮次只能是 1~3");
        }
        // 切轮前先收口上一轮的递补：窗口已关的空名额不再悬空，避免学生卡在
        // 「递补」状态既不算录取、又被禁止参加下一轮填报。
        offerService.reconcileClosedRounds();
        phaseService.setCurrentRound(round);
    }

    /**
     * 重置整体流程到初始阶段。
     *
     * <p>会清空志愿、面试评分、拟录取/Offer、面试排期、调剂记录、系统通知与面试相关 AI 留痕，
     * 把所有导师剩余名额恢复到总额，再把时间轴重置为「宣讲」、轮次回到第 1 轮。
     * 账号、学生档案、简历文件、简历草稿、私信与 AI 分身配置保留，重置后学生可重新填报。</p>
     *
     * <p>该方法不可撤销，前端要求管理员输入「重置」二次确认。</p>
     */
    @Transactional
    public Map<String, Object> resetAll() {
        int aiReviews = jdbc.update("DELETE FROM ai_reviews WHERE application_id IS NOT NULL");
        int interviewScores = jdbc.update("DELETE FROM interview_scores");
        int interviewResults = jdbc.update("DELETE FROM interview_results");
        int schedules = jdbc.update("DELETE FROM interview_schedules");
        int adjustRecords = jdbc.update("DELETE FROM adjust_records");
        int applications = jdbc.update("DELETE FROM applications");
        int notifications = jdbc.update("DELETE FROM notifications");
        int tutors = jdbc.update("UPDATE tutors SET remaining_quota = quota");

        phaseService.resetTimeline();

        Long adminId = UserContext.get().id();
        jdbc.update("""
                INSERT INTO operation_logs (user_id, role, action, target_type, detail)
                VALUES (?, 'SYS_ADMIN', 'RESET_PHASES', 'SYSTEM', ?)
                """, adminId, "重置到初始阶段：清空 " + applications + " 条志愿、"
                + interviewResults + " 条面试记录、" + notifications + " 条通知");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("applications", applications);
        result.put("interviewResults", interviewResults);
        result.put("interviewScores", interviewScores);
        result.put("schedules", schedules);
        result.put("adjustRecords", adjustRecords);
        result.put("notifications", notifications);
        result.put("aiReviews", aiReviews);
        result.put("tutors", tutors);
        result.put("round", 1);
        result.put("phase", phaseService.phaseMap(phaseService.active().orElse(null)));
        result.put("message", "已重置到初始阶段「宣讲」，志愿、面试、Offer 与调剂数据已清空");
        return result;
    }

    private void refreshStatuses() {
        LocalDateTime now = LocalDateTime.now();
        for (SelectionPhase phase : phaseService.list()) {
            String status = now.isBefore(phase.getStartAt()) ? "PENDING"
                    : now.isAfter(phase.getEndAt()) ? "CLOSED" : "ACTIVE";
            if (!status.equals(phase.getStatus())) {
                phase.setStatus(status);
                phaseMapper.updateById(phase);
            }
        }
    }

    /* ---------------- 导师与实训室 ---------------- */

    public List<Map<String, Object>> tutors() {
        return jdbc.queryForList("""
                SELECT t.id AS tutorId, t.user_id AS userId, u.username, u.name AS tutorName,
                       u.role AS userRole, u.status AS accountStatus,
                       CASE u.role WHEN 'LAB_ADMIN' THEN 'LEADER' ELSE 'TUTOR' END AS position,
                       CASE u.role WHEN 'LAB_ADMIN' THEN '实训室负责人' ELSE '实训讲师' END AS positionLabel,
                       CASE WHEN l.leader_id = u.id THEN 1 ELSE 0 END AS labLeader,
                       t.lab_id AS labId, l.name AS labName,
                       t.title, t.research_direction AS researchDirection, t.intro,
                       t.quota, t.remaining_quota AS remainingQuota, t.status,
                       (SELECT COUNT(*) FROM applications a
                         WHERE a.round_no = ? AND (a.tutor_1_id = t.id OR a.tutor_2_id = t.id OR a.tutor_3_id = t.id))
                                                    AS applicantCount
                  FROM tutors t
                  JOIN users u ON u.id = t.user_id
                  JOIN labs l  ON l.id = t.lab_id
                 ORDER BY t.lab_id, t.id
                """, phaseService.currentRound());
    }

    @Transactional
    public void saveTutor(TutorSaveReq req) {
        if (req.name() == null || req.name().isBlank()) {
            throw new BizException("请填写导师姓名");
        }
        if (req.labId() == null) {
            throw new BizException("请选择所属实训室");
        }
        int quota = req.quota() == null ? 0 : req.quota();
        if (quota < 0) {
            throw new BizException("名额不能为负数");
        }
        Lab lab = labMapper.selectById(req.labId());
        if (lab == null) {
            throw new BizException("实训室不存在");
        }

        if (req.id() == null) {
            if (req.username() == null || req.username().isBlank()) {
                throw new BizException("请填写登录账号");
            }
            Long exists = userMapper.selectCount(new QueryWrapper<User>().eq("username", req.username()));
            if (exists != null && exists > 0) {
                throw new BizException("登录账号已存在");
            }
            User user = new User();
            user.setUsername(req.username().trim());
            user.setName(req.name());
            user.setRole(Boolean.TRUE.equals(req.labLeader()) ? "LAB_ADMIN" : "TUTOR");
            user.setLabId(req.labId());
            user.setStatus(1);
            user.setPassword(passwordEncoder.encode("123456"));
            userMapper.insert(user);

            Tutor tutor = new Tutor();
            tutor.setUserId(user.getId());
            tutor.setLabId(req.labId());
            tutor.setTitle(req.title());
            tutor.setResearchDirection(req.researchDirection());
            tutor.setIntro(req.intro());
            tutor.setQuota(quota);
            tutor.setRemainingQuota(quota);
            tutor.setVersion(0);
            tutor.setStatus(1);
            tutorMapper.insert(tutor);

            if (Boolean.TRUE.equals(req.labLeader())) {
                assignLabLeader(req.labId(), user.getId());
            }
            return;
        }

        Tutor tutor = tutorMapper.selectById(req.id());
        if (tutor == null) {
            throw new BizException("导师不存在");
        }
        int used = tutor.getQuota() - tutor.getRemainingQuota();
        if (quota < used) {
            throw new BizException("已锁定 " + used + " 个名额，总名额不能小于该数量");
        }
        tutor.setQuota(quota);
        tutor.setRemainingQuota(quota - used);
        tutor.setLabId(req.labId());
        tutor.setTitle(req.title());
        tutor.setResearchDirection(req.researchDirection());
        tutor.setIntro(req.intro());
        tutorMapper.updateById(tutor);

        User user = userMapper.selectById(tutor.getUserId());
        if (user != null) {
            user.setName(req.name());
            user.setLabId(req.labId());
            userMapper.updateById(user);
            if (req.labLeader() != null) {
                applyLabLeader(tutor.getUserId(), req.labId(), Boolean.TRUE.equals(req.labLeader()));
            }
        }
    }

    /**
     * 授予 / 撤销实训室负责人身份：
     * 负责人 = users.role 变为 LAB_ADMIN（导师工作台内多出「实训室事务」）+ 该实训室 leader_id 指向本人。
     * 一个实训室只保留一位负责人，改派前需先取消原负责人，避免静默剥夺他人权限。
     */
    private void applyLabLeader(Long userId, Long labId, boolean leader) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            return;
        }
        if (leader) {
            assignLabLeader(labId, userId);
            if (!"LAB_ADMIN".equals(user.getRole())) {
                user.setRole("LAB_ADMIN");
                userMapper.updateById(user);
            }
            return;
        }
        jdbc.update("UPDATE labs SET leader_id = NULL WHERE leader_id = ?", userId);
        if ("LAB_ADMIN".equals(user.getRole())) {
            user.setRole("TUTOR");
            userMapper.updateById(user);
        }
    }

    private void assignLabLeader(Long labId, Long userId) {
        Lab lab = labMapper.selectById(labId);
        if (lab == null) {
            throw new BizException("实训室不存在");
        }
        // 自动撤销该室原负责人（若非本人），保证一室一负责人，无需管理员先手动取消
        if (lab.getLeaderId() != null && !lab.getLeaderId().equals(userId)) {
            User previous = userMapper.selectById(lab.getLeaderId());
            if (previous != null && "LAB_ADMIN".equals(previous.getRole())) {
                previous.setRole("TUTOR");
                userMapper.updateById(previous);
            }
        }
        // 一位导师最多负责一个实训室：清除其他室指向本人的 leader_id
        jdbc.update("UPDATE labs SET leader_id = NULL WHERE leader_id = ? AND id <> ?", userId, labId);
        jdbc.update("UPDATE labs SET leader_id = ? WHERE id = ?", userId, labId);
    }

    /* ---------------- 职位调整：实训室负责人 / 实训讲师 ----------------
       职位编码：users.role = LAB_ADMIN → 实训室负责人（LEADER）
                          TUTOR    → 实训讲师（TUTOR）
       labs.leader_id 记录每室负责人的账号 id，是「一室一负责人」的权威约束。
       下方方法是唯一的职位变更入口，saveTutor 的负责人开关也走同一套规则。
    */

    @Transactional
    public Map<String, Object> changeTutorPosition(Long tutorId, String position) {
        if (position == null || position.isBlank()) {
            throw new BizException("请指定目标职位");
        }
        boolean toLeader = "LEADER".equalsIgnoreCase(position);
        if (!toLeader && !"TUTOR".equalsIgnoreCase(position)) {
            throw new BizException("职位仅支持 LEADER（实训室负责人）或 TUTOR（实训讲师）");
        }
        Tutor tutor = tutorMapper.selectById(tutorId);
        if (tutor == null) {
            throw new BizException("导师不存在");
        }
        User user = userMapper.selectById(tutor.getUserId());
        if (user == null) {
            throw new BizException("导师账号不存在");
        }
        String role = user.getRole();
        if (!"TUTOR".equals(role) && !"LAB_ADMIN".equals(role)) {
            throw new BizException("该账号不是实训室成员，无法调整职位");
        }
        Long labId = tutor.getLabId();
        Lab lab = labMapper.selectById(labId);
        if (lab == null) {
            throw new BizException("所属实训室不存在");
        }
        boolean wasLeader = "LAB_ADMIN".equals(role);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tutorId", tutorId);
        result.put("userId", user.getId());
        result.put("tutorName", user.getName());
        result.put("labId", labId);
        result.put("labName", lab.getName());

        if (toLeader) {
            // 升为负责人：自动撤销该室原负责人，本人 role 升为 LAB_ADMIN
            if (lab.getLeaderId() != null && !lab.getLeaderId().equals(user.getId())) {
                User previous = userMapper.selectById(lab.getLeaderId());
                if (previous != null && "LAB_ADMIN".equals(previous.getRole())) {
                    previous.setRole("TUTOR");
                    userMapper.updateById(previous);
                    result.put("demotedPreviousLeader", previous.getName());
                }
            }
            if (!"LAB_ADMIN".equals(user.getRole())) {
                user.setRole("LAB_ADMIN");
                userMapper.updateById(user);
            }
            jdbc.update("UPDATE labs SET leader_id = NULL WHERE leader_id = ? AND id <> ?", user.getId(), labId);
            jdbc.update("UPDATE labs SET leader_id = ? WHERE id = ?", user.getId(), labId);
            result.put("position", "LEADER");
            result.put("positionLabel", "实训室负责人");
        } else {
            // 降为讲师：本人 role 降为 TUTOR；若原是本室负责人，leader_id 清空（实训室进入无负责人状态）
            if (wasLeader && lab.getLeaderId() != null && lab.getLeaderId().equals(user.getId())) {
                jdbc.update("UPDATE labs SET leader_id = NULL WHERE id = ?", labId);
                result.put("labLeaderless", true);
            }
            if ("LAB_ADMIN".equals(user.getRole())) {
                user.setRole("TUTOR");
                userMapper.updateById(user);
            }
            result.put("position", "TUTOR");
            result.put("positionLabel", "实训讲师");
        }
        return result;
    }

    @Transactional
    public void toggleTutor(Long tutorId, boolean enable) {
        Tutor tutor = tutorMapper.selectById(tutorId);
        if (tutor == null) {
            throw new BizException("导师不存在");
        }
        tutor.setStatus(enable ? 1 : 0);
        tutorMapper.updateById(tutor);
        User user = userMapper.selectById(tutor.getUserId());
        if (user != null) {
            user.setStatus(enable ? 1 : 0);
            userMapper.updateById(user);
        }
    }

    public List<Map<String, Object>> labs() {
        return jdbc.queryForList("""
                SELECT l.id, l.code, l.name, l.description, l.location, l.leader_id AS leaderId,
                       u.name AS leaderName, l.status,
                       l.tech_backend AS techBackend, l.tech_frontend AS techFrontend,
                       l.ai_direction AS aiDirection, l.output_types AS outputTypes,
                       l.achievements, l.training_mode AS trainingMode,
                       l.graduation_standard AS graduationStandard, l.suitable_for AS suitableFor,
                       (SELECT COUNT(*) FROM tutors t WHERE t.lab_id = l.id AND t.status = 1) AS tutorCount,
                       (SELECT COALESCE(SUM(t.quota), 0) FROM tutors t WHERE t.lab_id = l.id AND t.status = 1) AS totalQuota
                  FROM labs l LEFT JOIN users u ON u.id = l.leader_id
                 ORDER BY l.code
                """);
    }

    @Transactional
    public void saveLab(Long id, Map<String, Object> body) {
        String name = text(body.get("name"));
        if (name == null || name.isBlank()) {
            throw new BizException("请填写实训室名称");
        }
        Lab lab;
        if (id == null) {
            lab = new Lab();
            lab.setStatus(1);
            String code = text(body.get("code"));
            lab.setCode(code == null || code.isBlank() ? "LAB" + System.currentTimeMillis() % 10000 : code);
        } else {
            lab = labMapper.selectById(id);
            if (lab == null) {
                throw new BizException("实训室不存在");
            }
            lab.setCode(text(body.get("code")));
        }
        lab.setName(name);
        lab.setDescription(blankToNull(text(body.get("description"))));
        lab.setLocation(blankToNull(text(body.get("location"))));
        lab.setLeaderId(body.get("leaderId") == null ? null : Long.valueOf(String.valueOf(body.get("leaderId"))));
        lab.setTechBackend(blankToNull(text(body.get("techBackend"))));
        lab.setTechFrontend(blankToNull(text(body.get("techFrontend"))));
        lab.setAiDirection(blankToNull(text(body.get("aiDirection"))));
        lab.setOutputTypes(blankToNull(text(body.get("outputTypes"))));
        lab.setAchievements(blankToNull(text(body.get("achievements"))));
        lab.setTrainingMode(blankToNull(text(body.get("trainingMode"))));
        lab.setGraduationStandard(blankToNull(text(body.get("graduationStandard"))));
        lab.setSuitableFor(blankToNull(text(body.get("suitableFor"))));
        if (id == null) {
            labMapper.insert(lab);
        } else {
            labMapper.updateById(lab);
        }
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    /**
     * 学生名册。
     *
     * <p>「志愿状态」不能只看当前轮次：第 1 轮录取的学生在第 2/3 轮没有志愿行，
     * 若按当前轮次左连 applications，就会被显示成「未填报」。这里取每个学生的
     * 「有效志愿行」——已录取优先，其次当前轮次，最后是最近一轮未录取志愿。</p>
     *
     * <p>「在途结果」单独取面试记录里尚未落定的那条：递补（offer_status=2）与待确认
     * 拟录取（offer_status=1 且 confirm_status=0）。这两类学生还没有
     * {@code applications.final_tutor_id}，只看志愿表会被显示成「未录取」，
     * 而学生端的「我的 Offer」早就显示着递补顺位——两端对不上正是这个原因。
     * 在途结果不限轮次：上一轮的递补在本轮依旧有效。</p>
     */
    public List<Map<String, Object>> students() {
        int round = phaseService.currentRound();
        return jdbc.queryForList("""
                SELECT u.id AS studentId, u.username, u.name AS studentName, u.student_no AS studentNo,
                       u.phone, u.email,
                       sp.major, sp.class_name AS className, sp.grade, sp.gpa,
                       sp.skill_tags AS skillTags, sp.priority_score AS priorityScore,
                       a.id AS applicationId, a.round_no AS appliedRoundNo,
                       a.status AS applicationStatus, a.final_tutor_id AS finalTutorId,
                       CASE WHEN a.final_tutor_id IS NOT NULL THEN 1 ELSE 0 END AS matched,
                       CASE WHEN a.final_tutor_id IS NOT NULL THEN a.round_no END AS matchedRoundNo,
                       CASE WHEN a.round_no = ? THEN 1 ELSE 0 END AS appliedThisRound,
                       tu.name AS finalTutorName, l.name AS finalLabName,
                       pr.offer_status AS pendingStatus, pr.reserve_rank AS pendingRank,
                       pr.round_no AS pendingRoundNo, pr.confirm_deadline AS pendingDeadline,
                       ptu.name AS pendingTutorName, pl.name AS pendingLabName
                  FROM users u
                  LEFT JOIN student_profiles sp ON sp.user_id = u.id
                  LEFT JOIN applications a ON a.id = (
                        SELECT a2.id FROM applications a2
                         WHERE a2.student_id = u.id
                         ORDER BY (a2.final_tutor_id IS NOT NULL) DESC,
                                  (a2.round_no = ?) DESC, a2.round_no DESC, a2.id DESC
                         LIMIT 1)
                  LEFT JOIN interview_results pr ON pr.id = (
                        SELECT r.id FROM interview_results r
                         WHERE r.student_id = u.id
                           AND (r.offer_status = 2 OR (r.offer_status = 1 AND r.confirm_status = 0))
                         ORDER BY (r.offer_status = 1) DESC, r.round_no DESC, r.id DESC
                         LIMIT 1)
                  LEFT JOIN tutors pt ON pt.id = pr.tutor_id
                  LEFT JOIN users ptu ON ptu.id = pt.user_id
                  LEFT JOIN labs pl ON pl.id = pt.lab_id
                  LEFT JOIN tutors t ON t.id = a.final_tutor_id
                  LEFT JOIN users tu ON tu.id = t.user_id
                  LEFT JOIN labs l ON l.id = t.lab_id
                 WHERE u.role = 'STUDENT'
                 ORDER BY u.student_no
                """, round, round);
    }

    /**
     * 录入 / 修改学生信息。
     *
     * <p>新增时同时创建登录账号与学生档案：登录账号 = 学号，初始密码 123456，
     * 学生可直接用自己的学号登录填报。修改时学号可调整，但仍须全库唯一。</p>
     */
    @Transactional
    public void saveStudent(StudentSaveReq req) {
        String studentNo = trimToNull(req.studentNo());
        String name = trimToNull(req.name());
        if (studentNo == null) {
            throw new BizException("请填写学号");
        }
        if (!studentNo.matches("[A-Za-z0-9_-]{3,30}")) {
            throw new BizException("学号只能包含字母、数字、下划线或短横线，长度 3~30 位");
        }
        if (name == null) {
            throw new BizException("请填写姓名");
        }
        if (name.length() > 50) {
            throw new BizException("姓名不能超过 50 个字符");
        }
        if (req.gpa() != null && (req.gpa().compareTo(BigDecimal.ZERO) < 0
                || req.gpa().compareTo(new BigDecimal("4")) > 0)) {
            throw new BizException("GPA 需在 0~4 之间");
        }
        if (req.priorityScore() != null && req.priorityScore().compareTo(BigDecimal.ZERO) < 0) {
            throw new BizException("优先级权重不能为负数");
        }
        BigDecimal gpa = req.gpa();
        BigDecimal priority = req.priorityScore() != null ? req.priorityScore()
                : (gpa == null ? null : gpa.multiply(new BigDecimal("20")).setScale(2, java.math.RoundingMode.HALF_UP));

        if (req.id() == null) {
            Integer dup = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE username = ? OR student_no = ?",
                    Integer.class, studentNo, studentNo);
            if (dup != null && dup > 0) {
                throw new BizException("学号「" + studentNo + "」已存在，不能重复录入");
            }
            User user = new User();
            user.setUsername(studentNo);
            user.setName(name);
            user.setRole("STUDENT");
            user.setStudentNo(studentNo);
            user.setPhone(trimToNull(req.phone()));
            user.setEmail(trimToNull(req.email()));
            user.setStatus(1);
            user.setPassword(passwordEncoder.encode(DEFAULT_STUDENT_PASSWORD));
            userMapper.insert(user);
            insertProfile(user.getId(), req, priority);
            return;
        }

        User user = userMapper.selectById(req.id());
        if (user == null || !"STUDENT".equals(user.getRole())) {
            throw new BizException("学生不存在");
        }
        if (!studentNo.equals(user.getStudentNo())) {
            Integer dup = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE id <> ? AND (username = ? OR student_no = ?)",
                    Integer.class, user.getId(), studentNo, studentNo);
            if (dup != null && dup > 0) {
                throw new BizException("学号「" + studentNo + "」已被其他账号使用");
            }
        }
        // 用显式 SQL 而非实体更新：清空手机/邮箱等字段时要能真正写入 NULL
        jdbc.update("""
                UPDATE users SET username = ?, student_no = ?, name = ?, phone = ?, email = ?
                 WHERE id = ?
                """, studentNo, studentNo, name, trimToNull(req.phone()), trimToNull(req.email()), user.getId());
        if (jdbc.update("""
                UPDATE student_profiles
                   SET major = ?, class_name = ?, grade = ?, gpa = ?, skill_tags = ?, priority_score = ?
                 WHERE user_id = ?
                """, trimToNull(req.major()), trimToNull(req.className()), trimToNull(req.grade()),
                gpa, trimToNull(req.skillTags()), priority, user.getId()) == 0) {
            insertProfile(user.getId(), req, priority);
        }
    }

    private void insertProfile(Long userId, StudentSaveReq req, BigDecimal priority) {
        jdbc.update("""
                INSERT INTO student_profiles (user_id, major, class_name, grade, gpa, skill_tags, priority_score)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, userId, trimToNull(req.major()), trimToNull(req.className()), trimToNull(req.grade()),
                req.gpa(), trimToNull(req.skillTags()), priority);
    }

    /**
     * 批量录入学生：逐条校验、逐条落库，返回每一条的成功 / 失败原因。
     *
     * <p>不做整体回滚——某一条格式错误或学号重复不影响其他学生录入；
     * 前端按 row 展示失败清单，管理员修正后可只重提失败项。</p>
     */
    @Transactional
    public Map<String, Object> saveStudents(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            throw new BizException("请提供学生数据");
        }
        if (rows.size() > 500) {
            throw new BizException("单次最多录入 500 名学生，请分批提交");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int success = 0;
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            int no = i + 1;
            String studentNo = trimmed(row.get("studentNo"));
            String name = trimmed(row.get("name"));
            try {
                if (studentNo == null) {
                    throw new BizException("请填写学号");
                }
                if (name == null) {
                    throw new BizException("请填写姓名");
                }
                if (!seen.add(studentNo)) {
                    throw new BizException("学号「" + studentNo + "」在本批次中重复");
                }
                BigDecimal gpa = decimal(row.get("gpa"), "GPA");
                BigDecimal priority = decimal(row.get("priorityScore"), "优先级权重");
                saveStudent(new StudentSaveReq(null, studentNo, name, trimmed(row.get("major")),
                        trimmed(row.get("className")), trimmed(row.get("grade")), gpa,
                        trimmed(row.get("skillTags")), priority,
                        trimmed(row.get("phone")), trimmed(row.get("email"))));
                success++;
                items.add(batchItem(no, studentNo, name, true, "录入成功"));
            } catch (BizException e) {
                items.add(batchItem(no, studentNo, name, false, e.getMessage()));
            } catch (Exception e) {
                log.warn("批量录入学生第 {} 条失败：{}", no, e.getMessage(), e);
                items.add(batchItem(no, studentNo, name, false, "录入失败，请检查数据后重试"));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", rows.size());
        result.put("successCount", success);
        result.put("failCount", rows.size() - success);
        result.put("items", items);
        return result;
    }

    private Map<String, Object> batchItem(int row, String studentNo, String name, boolean success, String message) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("row", row);
        item.put("studentNo", studentNo);
        item.put("name", name);
        item.put("success", success);
        item.put("message", message);
        return item;
    }

    /** 批量录入的数值字段：空串按 null 处理，非数字给出带字段名的可读提示。 */
    private BigDecimal decimal(Object value, String label) {
        String raw = trimmed(value);
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException e) {
            throw new BizException(label + "「" + raw + "」不是有效数字");
        }
    }

    /** 批量录入的文本字段：统一 trim，空串转 null（与 {@link #text(Object)} 的导出语义区分）。 */
    private String trimmed(Object value) {
        if (value == null) {
            return null;
        }
        String t = String.valueOf(value).trim();
        return t.isEmpty() ? null : t;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /* ---------------- 结果公示与导出 ---------------- */

    /**
     * 结果公示名单。
     *
     * <p>取每个学生「最后一次录取」的志愿行（一名学生最终只会有一条录取记录），
     * 面试成绩按 application_id + tutor_id 精确关联，避免同一位导师跨轮多次面试时
     * 产生重复行或取到别轮成绩；调剂方式也只认指向最终导师的那条调剂记录。</p>
     *
     * <p>录取方式多一类「递补录取」：由递补顺延而来的记录带 {@code promoted=1}，
     * 不计入调剂，也不该被笼统地写成「双选录取」。</p>
     */
    public List<Map<String, Object>> results() {
        return jdbc.queryForList("""
                SELECT u.name AS studentName, u.student_no AS studentNo, sp.major, sp.class_name AS className,
                       l.name AS labName, tu.name AS tutorName, t.title,
                       a.round_no AS roundNo, r.score, COALESCE(r.promoted, 0) AS promoted,
                       (SELECT ar.adjust_type FROM adjust_records ar
                         WHERE ar.student_id = u.id AND ar.to_tutor_id = a.final_tutor_id
                         ORDER BY ar.id DESC LIMIT 1) AS adjustType
                  FROM applications a
                  JOIN (SELECT student_id, MAX(round_no) AS round_no
                          FROM applications WHERE final_tutor_id IS NOT NULL
                         GROUP BY student_id) m
                    ON m.student_id = a.student_id AND m.round_no = a.round_no
                  JOIN users u  ON u.id = a.student_id
                  JOIN tutors t ON t.id = a.final_tutor_id
                  JOIN users tu ON tu.id = t.user_id
                  JOIN labs l   ON l.id = t.lab_id
                  LEFT JOIN student_profiles sp ON sp.user_id = u.id
                  LEFT JOIN interview_results r ON r.application_id = a.id AND r.tutor_id = a.final_tutor_id
                 WHERE a.final_tutor_id IS NOT NULL
                 ORDER BY l.id, tu.name, u.student_no
                """);
    }

    public Map<String, Object> adjustPreview() {
        return adjustService.preview();
    }

    public byte[] exportResults() throws IOException {
        List<Map<String, Object>> rows = results();
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("录取名单");
            String[] headers = {"序号", "学号", "姓名", "专业", "班级", "实训室", "导师", "职称", "轮次", "面试成绩", "录取方式"};

            CellStyle headerStyle = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            headerStyle.setFont(font);

            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(headerStyle);
            }
            int index = 1;
            for (Map<String, Object> row : rows) {
                Row r = sheet.createRow(index);
                r.createCell(0).setCellValue(index);
                r.createCell(1).setCellValue(text(row.get("studentNo")));
                r.createCell(2).setCellValue(text(row.get("studentName")));
                r.createCell(3).setCellValue(text(row.get("major")));
                r.createCell(4).setCellValue(text(row.get("className")));
                r.createCell(5).setCellValue(text(row.get("labName")));
                r.createCell(6).setCellValue(text(row.get("tutorName")));
                r.createCell(7).setCellValue(text(row.get("title")));
                r.createCell(8).setCellValue("第 " + text(row.get("roundNo")) + " 轮");
                r.createCell(9).setCellValue(text(row.get("score")));
                r.createCell(10).setCellValue(admitLabel(row));
                index++;
            }
            int[] widths = {6, 14, 10, 16, 14, 20, 10, 10, 10, 10, 16};
            for (int i = 0; i < widths.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    public String exportFileName() {
        return "录取名单-" + LocalDateTime.now().format(TS) + ".xlsx";
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 录取方式：调剂优先（调剂本身会覆盖递补来源），其次「递补录取」，最后才是双选录取。
     */
    private String admitLabel(Map<String, Object> row) {
        Object adjustType = row.get("adjustType");
        if (adjustType != null) {
            return adjustLabel(adjustType);
        }
        Object promoted = row.get("promoted");
        if (promoted instanceof Number n && n.intValue() == 1) {
            return "递补录取";
        }
        return "双选录取";
    }

    private String adjustLabel(Object type) {
        if (type == null) {
            return "双选录取";
        }
        int t = ((Number) type).intValue();
        return switch (t) {
            case 1 -> "实训室内调剂";
            case 2 -> "全院调剂";
            case 3 -> "人工兜底";
            default -> "双选录取";
        };
    }
}
