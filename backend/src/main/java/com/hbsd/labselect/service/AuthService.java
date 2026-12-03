package com.hbsd.labselect.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hbsd.labselect.common.BizException;
import com.hbsd.labselect.common.JwtUtil;
import com.hbsd.labselect.common.PasswordPolicy;
import com.hbsd.labselect.common.UserContext;
import com.hbsd.labselect.dto.LoginReq;
import com.hbsd.labselect.dto.PasswordChangeReq;
import com.hbsd.labselect.entity.Lab;
import com.hbsd.labselect.entity.Tutor;
import com.hbsd.labselect.entity.User;
import com.hbsd.labselect.mapper.LabMapper;
import com.hbsd.labselect.mapper.TutorMapper;
import com.hbsd.labselect.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 分端登录。四类账号共用一张 users 表，但登录入口与账号身份必须匹配，不能越界：
 *   STUDENT   学生端
 *   TUTOR     导师端（导师事务）
 *   LAB_ADMIN 导师端（导师事务 + 实训室事务，即实训室负责人）
 *   SYS_ADMIN 管理员端
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    /** 登录入口 → 允许进入的账号身份 */
    private static final Map<String, Set<String>> PORTAL_ROLES = Map.of(
            "STUDENT", Set.of("STUDENT"),
            "TUTOR", Set.of("TUTOR", "LAB_ADMIN"),
            "ADMIN", Set.of("SYS_ADMIN"));

    private static final Map<String, String> PORTAL_LABEL = Map.of(
            "STUDENT", "学生端",
            "TUTOR", "导师端",
            "ADMIN", "管理员端");

    private final UserMapper userMapper;
    private final TutorMapper tutorMapper;
    private final LabMapper labMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final PhaseService phaseService;
    private final JdbcTemplate jdbc;

    public Map<String, Object> login(LoginReq req) {
        User user = userMapper.selectOne(new QueryWrapper<User>().eq("username", req.username().trim()));
        if (user == null || !passwordEncoder.matches(req.password(), user.getPassword())) {
            throw new BizException(401, "账号或密码错误");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            throw new BizException(403, "该账号已停用，请联系管理员");
        }
        requirePortalMatch(req.portal(), user.getRole());

        user.setLastLoginAt(LocalDateTime.now());
        userMapper.updateById(user);

        Tutor tutor = tutorMapper.selectOne(new QueryWrapper<Tutor>().eq("user_id", user.getId()));
        Lab lab = user.getLabId() == null ? null : labMapper.selectById(user.getLabId());
        String token = jwtUtil.issue(user.getId(), user.getRole(), user.getName(), user.getLabId(),
                tutor == null ? null : tutor.getId());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", token);
        result.put("user", profileOf(user, tutor, lab));
        result.put("phase", phaseService.now());
        return result;
    }

    /** 校验账号身份与登录入口是否匹配，防止跨端登录。 */
    private void requirePortalMatch(String rawPortal, String role) {
        String portal = rawPortal == null ? "" : rawPortal.trim().toUpperCase();
        Set<String> allowed = PORTAL_ROLES.get(portal);
        if (allowed == null) {
            throw new BizException(400, "请选择登录入口");
        }
        if (role == null || role.isBlank() || !allowed.contains(role)) {
            throw new BizException(403, "该账号不属于「" + PORTAL_LABEL.get(portal) + "」，请从对应入口登录");
        }
    }

    public Map<String, Object> me() {
        UserContext.CurrentUser current = UserContext.get();
        User user = userMapper.selectById(current.id());
        if (user == null) {
            throw BizException.unauthorized();
        }
        Tutor tutor = tutorMapper.selectOne(new QueryWrapper<Tutor>().eq("user_id", user.getId()));
        Lab lab = user.getLabId() == null ? null : labMapper.selectById(user.getLabId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("user", profileOf(user, tutor, lab));
        result.put("phase", phaseService.now());
        return result;
    }

    /**
     * 修改密码（学生 / 导师 / 管理员三端共用）。
     *
     * <p>校验顺序：原密码正确 → 新密码不等于原密码 → 密码强度达标。
     * 新密码与原密码「相同」按 BCrypt 比对判断，而不是字符串比较——
     * 用户可能只是把同一个密码换个大小写再输一遍，这类情况同样应被拒绝。</p>
     *
     * <p>改密成功后写入操作日志，便于管理员追溯；当前登录态（无状态 JWT）不强制失效，
     * 前端会提示用户下次登录使用新密码。</p>
     */
    @Transactional
    public Map<String, Object> changePassword(PasswordChangeReq req) {
        Long userId = UserContext.get().id();
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized();
        }
        if (!passwordEncoder.matches(req.oldPassword(), user.getPassword())) {
            throw new BizException("原密码不正确");
        }
        String newPassword = req.newPassword();
        if (passwordEncoder.matches(newPassword, user.getPassword()) || newPassword.equals(req.oldPassword())) {
            throw new BizException("新密码不能与原密码相同");
        }
        PasswordPolicy.validate(newPassword, user.getUsername());

        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);

        int strength = PasswordPolicy.strength(newPassword);
        jdbc.update("""
                INSERT INTO operation_logs (user_id, role, action, target_type, detail)
                VALUES (?, ?, 'CHANGE_PASSWORD', 'USER', ?)
                """, userId, user.getRole(), "修改登录密码（强度：" + PasswordPolicy.strengthLabel(strength) + "）");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("username", user.getUsername());
        result.put("strength", strength);
        result.put("strengthLabel", PasswordPolicy.strengthLabel(strength));
        result.put("message", "密码已修改，请使用新密码重新登录");
        return result;
    }

    private Map<String, Object> profileOf(User user, Tutor tutor, Lab lab) {
        List<String> caps = new ArrayList<>();
        switch (user.getRole()) {
            case "STUDENT" -> caps.add("STUDENT");
            case "TUTOR" -> caps.add("TUTOR_WORK");
            case "LAB_ADMIN" -> {
                if (tutor != null) {
                    caps.add("TUTOR_WORK");
                }
                caps.add("LAB_MANAGE");
            }
            case "SYS_ADMIN" -> caps.add("ADMIN");
            default -> {
            }
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", user.getId());
        map.put("username", user.getUsername());
        map.put("name", user.getName());
        map.put("role", user.getRole());
        map.put("roleLabel", roleLabel(user.getRole()));
        map.put("caps", caps);
        map.put("studentNo", user.getStudentNo());
        map.put("labId", user.getLabId());
        map.put("labName", lab == null ? null : lab.getName());
        map.put("tutorId", tutor == null ? null : tutor.getId());
        map.put("tutorTitle", tutor == null ? null : tutor.getTitle());
        return map;
    }

    public static String roleLabel(String role) {
        return switch (role) {
            case "STUDENT" -> "学生";
            case "TUTOR" -> "导师";
            case "LAB_ADMIN" -> "实训室管理员";
            case "SYS_ADMIN" -> "系统管理员";
            default -> role;
        };
    }
}
