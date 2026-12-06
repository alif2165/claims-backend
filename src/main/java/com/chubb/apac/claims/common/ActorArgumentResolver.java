package com.chubb.apac.claims.common;

import com.chubb.apac.claims.common.error.UnauthenticatedException;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Resolves {@link Actor} controller parameters from X-Actor-Id / X-Actor-Role.
 * Stand-in for real authentication (out of scope): swapping this for a JWT-based
 * resolver would not change any controller or service.
 */
public class ActorArgumentResolver implements HandlerMethodArgumentResolver {

    public static final String ACTOR_ID_HEADER = "X-Actor-Id";
    public static final String ACTOR_ROLE_HEADER = "X-Actor-Role";

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType().equals(Actor.class);
    }

    @Override
    public Actor resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                 NativeWebRequest request, WebDataBinderFactory binderFactory) {
        String id = request.getHeader(ACTOR_ID_HEADER);
        String role = request.getHeader(ACTOR_ROLE_HEADER);
        if (id == null || id.isBlank() || role == null || role.isBlank()) {
            throw new UnauthenticatedException("Missing " + ACTOR_ID_HEADER + " or " + ACTOR_ROLE_HEADER + " header");
        }
        try {
            return new Actor(id.trim(), Role.valueOf(role.trim().toUpperCase()));
        } catch (IllegalArgumentException e) {
            throw new UnauthenticatedException("Unknown role: " + role);
        }
    }
}
