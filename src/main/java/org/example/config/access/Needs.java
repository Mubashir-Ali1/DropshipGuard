package org.example.config.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * What a team member's role must allow to call this endpoint: any one of the listed permissions is enough
 * ({@link Perm#ANYONE}: every team member). On the method, or on its class for all its methods (the method wins).
 *
 * <p>Only team members are limited: a VA and the owner can do everything in their own business. Every
 * {@code @Access(USER)} endpoint needs one ({@code AccessCoverageTest}); a member's call to an endpoint without it
 * is refused.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Needs {

    Perm[] value();
}
