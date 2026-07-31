package com.example.tasksyncprojectmanagementapp.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.Objects;
import java.util.TimeZone;

/**
 * Pure decision and identity policy for task deadline notifications.
 */
public final class TaskNotificationPolicy {

    public enum Decision {
        NONE,
        TODAY,
        TOMORROW,
        OVERDUE
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private TaskNotificationPolicy() {
    }

    public static Decision decide(
            String dueDate,
            String taskStatus,
            boolean deleted,
            String todayIsoDate
    ) {
        if (!ValidationUtils.isIsoDate(todayIsoDate)) {
            throw new IllegalArgumentException("todayIsoDate must use yyyy-MM-dd");
        }
        if (deleted
                || TaskStatus.isCompleted(taskStatus)
                || !ValidationUtils.isIsoDate(dueDate)) {
            return Decision.NONE;
        }

        if (dueDate.compareTo(todayIsoDate) < 0) {
            return Decision.OVERDUE;
        }
        if (dueDate.equals(todayIsoDate)) {
            return Decision.TODAY;
        }
        if (dueDate.equals(dayAfter(todayIsoDate))) {
            return Decision.TOMORROW;
        }
        return Decision.NONE;
    }

    public static Decision decide(
            String dueDate,
            String taskStatus,
            long deletedAtMillis,
            String todayIsoDate
    ) {
        ValidationUtils.requireNonNegativeTimestamp(deletedAtMillis, "deletedAt");
        return decide(dueDate, taskStatus, deletedAtMillis > 0L, todayIsoDate);
    }

    /**
     * A stable ID used to update or cancel the same task notification after rescheduling.
     */
    public static int stableNotificationId(String userStableId, String taskStableId) {
        String user = ValidationUtils.requireStableId(userStableId);
        String task = ValidationUtils.requireStableId(taskStableId);
        byte[] digest = sha256("notification-id-v1\u001f" + user + '\u001f' + task);
        int id = ((digest[0] & 0x7f) << 24)
                | ((digest[1] & 0xff) << 16)
                | ((digest[2] & 0xff) << 8)
                | (digest[3] & 0xff);
        return id == 0 ? 1 : id;
    }

    /**
     * Fingerprints the state that produced a notification.
     *
     * <p>The current date is intentionally excluded. Therefore, an unchanged overdue task keeps
     * the same fingerprint and is not re-notified on every worker run. Rescheduling or editing the
     * task changes the fingerprint.</p>
     */
    public static String fingerprint(
            String userStableId,
            String taskStableId,
            String dueDate,
            String taskStatus,
            long updatedAtMillis,
            Decision decision
    ) {
        String user = ValidationUtils.requireStableId(userStableId);
        String task = ValidationUtils.requireStableId(taskStableId);
        ValidationUtils.requireIsoDate(dueDate, "dueDate");
        ValidationUtils.requireNonNegativeTimestamp(updatedAtMillis, "updatedAt");
        Decision nonNullDecision = Objects.requireNonNull(decision, "decision");
        if (nonNullDecision == Decision.NONE) {
            throw new IllegalArgumentException("Cannot fingerprint a suppressed notification");
        }

        String canonicalStatus = TaskStatus.requireKnown(taskStatus);
        byte[] digest = sha256(
                "notification-fingerprint-v1\u001f"
                        + user + '\u001f'
                        + task + '\u001f'
                        + dueDate + '\u001f'
                        + canonicalStatus + '\u001f'
                        + updatedAtMillis + '\u001f'
                        + nonNullDecision.name()
        );
        return toHex(digest);
    }

    private static byte[] sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        for (int index = 0; index < bytes.length; index++) {
            int value = bytes[index] & 0xff;
            result[index * 2] = HEX[value >>> 4];
            result[index * 2 + 1] = HEX[value & 0x0f];
        }
        return new String(result);
    }

    private static String dayAfter(String isoDate) {
        SimpleDateFormat format = isoDateFormat();
        try {
            Date parsed = format.parse(isoDate);
            if (parsed == null) {
                throw new IllegalArgumentException("todayIsoDate must use yyyy-MM-dd");
            }
            Calendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            calendar.setTime(parsed);
            calendar.add(Calendar.DAY_OF_MONTH, 1);
            return format.format(calendar.getTime());
        } catch (ParseException impossibleAfterValidation) {
            throw new IllegalArgumentException(
                    "todayIsoDate must use yyyy-MM-dd",
                    impossibleAfterValidation
            );
        }
    }

    private static SimpleDateFormat isoDateFormat() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setLenient(false);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format;
    }
}
