package org.example.config.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Who may call an API endpoint. Every controller method needs one (on the method or its class): a call to a method
 * without it is refused, and {@code AccessCoverageTest} fails the build.
 *
 * <ul>
 *   <li>{@link Rule#PUBLIC}: anyone, no sign-in (sign-in itself, the AliExpress callback).</li>
 *   <li>{@link Rule#OWNER}: the owner only.</li>
 *   <li>{@link Rule#MANAGER}: the head of a team, a VA or the owner, never a team member (managing the team).</li>
 *   <li>{@link Rule#USER}: any signed-in user, but only on their own data. Every client reference in the call is
 *       checked: a {@code clientId}, a record id ({@code orderId}, {@code itemId}, {@code batchId}, {@code alertId},
 *       {@code productId}, or {@code id} as named by {@link #id()}), and a {@code clientId} / {@code itemId} in the
 *       request body. A record that belongs to another user's client is refused.</li>
 * </ul>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Access {

    Rule value() default Rule.USER;

    /** What the {@code id} request parameter or {@code {id}} path variable points to, if the endpoint has one. */
    Kind id() default Kind.NONE;

    enum Rule {PUBLIC, USER, MANAGER, OWNER}

    /** Records that belong to a client. */
    enum Kind {
        NONE,
        CLIENT,
        SALES_ORDER,
        ITEM,
        BATCH,
        ALERT,
        PURCHASE_ORDER,
        TRACKER,
        DROPSHIP_ORDER,
        DROPSHIP_PRODUCT
    }
}
