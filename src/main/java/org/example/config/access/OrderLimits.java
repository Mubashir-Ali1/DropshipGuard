package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.BusinessException;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Two optional limits a VA can put on a team role (My team → Roles), both off by default:
 *
 * <ul>
 *   <li>{@code lockAfterDays}: orders dated more than this many days ago can't be added, changed or deleted by the
 *       role's members, so figures already sent to the client stay as they were.</li>
 *   <li>{@code ownOrdersOnly}: members change and delete only the orders they added themselves.</li>
 * </ul>
 *
 * They apply to team members only; the VA and the owner are never limited.
 */
public record OrderLimits(Integer lockAfterDays, boolean ownOrdersOnly) {

    public static final OrderLimits NONE = new OrderLimits(null, false);
    public static final int MAX_LOCK_DAYS = 365;

    public boolean any() {
        return lockAfterDays != null || ownOrdersOnly;
    }

    /** The first order date a member may still add or change (null = no lock). */
    public LocalDate firstOpenDay(LocalDate today) {
        return lockAfterDays == null ? null : today.minusDays(lockAfterDays);
    }

    /**
     * Throws 403 when the caller is a team member whose role keeps them away from this order.
     *
     * @param createdBy who added the order (null on old orders: counts as "not theirs")
     * @param orderDay  the order's date (null: not checked)
     * @param what      "change" / "delete" / "add", used in the message
     */
    public static void check(String createdBy, LocalDate orderDay, String what) {
        AuthUser u = HiddenFieldsModule.caller();
        if (u == null || !u.member()) {
            return;
        }
        OrderLimits l = u.limits() == null ? NONE : u.limits();
        if (l.ownOrdersOnly() && !"add".equals(what) && (createdBy == null || !createdBy.equals(u.id()))) {
            throw BusinessException.forbidden("Your role lets you " + what + " only orders you added yourself. Ask your VA.");
        }
        LocalDate open = l.firstOpenDay(today());
        if (open != null && orderDay != null && orderDay.isBefore(open)) {
            throw BusinessException.forbidden("Orders older than " + l.lockAfterDays() + " day" + (l.lockAfterDays() == 1 ? "" : "s")
                    + " are locked for your role, so you can't " + what + " this one. Ask your VA.");
        }
    }

    /** Today in the caller's time zone (the zone header), else the server's. */
    static LocalDate today() {
        try {
            var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes s) {
                String zone = s.getRequest().getHeader("zone");
                if (zone != null && !zone.isBlank()) {
                    return LocalDate.now(ZoneId.of(zone.trim()));
                }
            }
        } catch (RuntimeException ignored) {
            // an unknown zone falls back to the server's
        }
        return LocalDate.now();
    }

    /** The day an instant falls on in the caller's zone. */
    public static LocalDate dayOf(java.time.Instant at) {
        if (at == null) {
            return null;
        }
        try {
            var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes s) {
                String zone = s.getRequest().getHeader("zone");
                if (zone != null && !zone.isBlank()) {
                    return at.atZone(ZoneId.of(zone.trim())).toLocalDate();
                }
            }
        } catch (RuntimeException ignored) {
            // fall through
        }
        return at.atZone(ZoneId.systemDefault()).toLocalDate();
    }
}
