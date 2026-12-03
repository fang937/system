package com.hbsd.labselect.common;

import java.util.ArrayList;
import java.util.List;

/**
 * 密码强度规则（前后端同一套口径）。
 *
 * <p>要求：长度 8~32；至少包含大写字母、小写字母、数字、符号中的 3 类；
 * 不含空格；不得与登录账号相同。前端在提交前用同一套规则实时提示，
 * 后端再校验一次——前端提示只是体验，最终以后端为准。</p>
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 32;
    public static final int MIN_CLASSES = 3;

    /** 强度：0 弱（不满足要求） / 1 中 / 2 强 */
    public static final int WEAK = 0;
    public static final int MEDIUM = 1;
    public static final int STRONG = 2;

    private static final String SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?/|~`";

    private PasswordPolicy() {
    }

    public static boolean hasUpper(String pwd) {
        return pwd != null && pwd.chars().anyMatch(Character::isUpperCase);
    }

    public static boolean hasLower(String pwd) {
        return pwd != null && pwd.chars().anyMatch(Character::isLowerCase);
    }

    public static boolean hasDigit(String pwd) {
        return pwd != null && pwd.chars().anyMatch(Character::isDigit);
    }

    public static boolean hasSymbol(String pwd) {
        return pwd != null && pwd.chars().anyMatch(c -> SYMBOLS.indexOf(c) >= 0);
    }

    /** 已使用的字符类别数量（大写 / 小写 / 数字 / 符号） */
    public static int classCount(String pwd) {
        int n = 0;
        if (hasUpper(pwd)) {
            n++;
        }
        if (hasLower(pwd)) {
            n++;
        }
        if (hasDigit(pwd)) {
            n++;
        }
        if (hasSymbol(pwd)) {
            n++;
        }
        return n;
    }

    /**
     * 逐条列出不合格项，每条都是可以直接展示给用户的中文说明。
     * 返回空列表表示通过。
     */
    public static List<String> violations(String pwd, String username) {
        List<String> list = new ArrayList<>();
        if (pwd == null || pwd.isEmpty()) {
            list.add("请输入新密码");
            return list;
        }
        if (pwd.length() < MIN_LENGTH) {
            list.add("长度不足：至少 " + MIN_LENGTH + " 位（当前 " + pwd.length() + " 位）");
        }
        if (pwd.length() > MAX_LENGTH) {
            list.add("长度超限：最多 " + MAX_LENGTH + " 位（当前 " + pwd.length() + " 位）");
        }
        if (pwd.chars().anyMatch(Character::isWhitespace)) {
            list.add("不能包含空格");
        }
        if (pwd.chars().anyMatch(c -> c > 127)) {
            list.add("只能使用英文字母、数字和常见符号（不支持中文或全角字符）");
        }
        int classes = classCount(pwd);
        if (classes < MIN_CLASSES) {
            List<String> missing = new ArrayList<>();
            if (!hasUpper(pwd)) {
                missing.add("大写字母");
            }
            if (!hasLower(pwd)) {
                missing.add("小写字母");
            }
            if (!hasDigit(pwd)) {
                missing.add("数字");
            }
            if (!hasSymbol(pwd)) {
                missing.add("符号");
            }
            list.add("强度不足：需包含大写字母、小写字母、数字、符号中的至少 " + MIN_CLASSES
                    + " 类（当前 " + classes + " 类，还缺 " + String.join("、", missing) + "）");
        }
        if (username != null && !username.isBlank() && pwd.equalsIgnoreCase(username)) {
            list.add("新密码不能与登录账号相同");
        }
        return list;
    }

    /** 强度分级：满足最低要求才算「中」，四类齐全且不短于 12 位算「强」。 */
    public static int strength(String pwd) {
        if (pwd == null || !violations(pwd, null).isEmpty()) {
            return WEAK;
        }
        if (classCount(pwd) >= 4 && pwd.length() >= 12) {
            return STRONG;
        }
        return MEDIUM;
    }

    public static String strengthLabel(int strength) {
        return switch (strength) {
            case STRONG -> "强";
            case MEDIUM -> "中";
            default -> "弱";
        };
    }

    /** 校验并抛出带完整原因的业务异常。 */
    public static void validate(String pwd, String username) {
        List<String> problems = violations(pwd, username);
        if (!problems.isEmpty()) {
            throw new BizException("密码不符合要求：" + String.join("；", problems));
        }
    }
}
