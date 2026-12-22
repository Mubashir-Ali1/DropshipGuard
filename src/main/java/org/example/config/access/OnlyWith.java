package org.example.config.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A number or detail only team members with these permissions may see (all of them). For a member whose role lacks
 * one, the field goes out as {@code null} (a list as {@code []}) in every API answer: {@link HiddenFieldsModule}.
 * VAs and the owner always see everything.
 *
 * <p>Put it on the field of an entity or a response view. {@code HiddenFieldsCoverageTest} makes sure every
 * money / contact field carries it, or is listed there as fine to show.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.RECORD_COMPONENT})
public @interface OnlyWith {

    Perm[] value();
}
