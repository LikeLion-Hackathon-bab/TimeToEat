package com.example.timetoeat.global.auth;

import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 로그인한 회원 id 를 컨트롤러 인자로 받는다. {@code @AuthenticationPrincipal(expression = "memberId")} 와 같다.
 * 스프링 시큐리티가 메타 애너테이션을 그대로 읽으므로 따로 리졸버를 두지 않는다.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@AuthenticationPrincipal(expression = "memberId")
public @interface LoginMemberId {
}
