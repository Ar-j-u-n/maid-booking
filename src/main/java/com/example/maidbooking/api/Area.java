package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Which part of the portal an admin endpoint belongs to, and so which admin roles may call it (see
 * {@link AdminArea}): a GET needs a role that can read the area, anything else one that can change it. On the class
 * or the method (the method wins), next to {@code @Access(ADMIN)}. An admin endpoint without it is
 * {@link AdminArea#GENERAL}: every admin reads, owners and operations change.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Area {

    AdminArea value();
}
