package com.eduhub.global.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * /api 밖의 GET·HEAD 요청과 일치한다 (D-56). /api 밖에는 정적 파일(프론트 빌드 결과)만 있으므로
 * web-root 설정 유무와 상관없이 로그인 없이 공개한다. /api와 /api/ 아래는 일치하지 않는다.
 * 경로 비교는 MVC와 같은 방식(디코딩된 세그먼트)인 PathPatternRequestMatcher로 한다.
 * 인코딩된 문자열(/%61pi)을 그대로 비교하면 /api 아래 보호 경로가 공개로 판정되는 우회가 생긴다.
 */
public class NonApiReadMatcher implements RequestMatcher {

	private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();

	private static final RequestMatcher API = PATHS.matcher("/api/**");
	private static final RequestMatcher GET = PATHS.matcher(HttpMethod.GET, "/**");
	private static final RequestMatcher HEAD = PATHS.matcher(HttpMethod.HEAD, "/**");

	@Override
	public boolean matches(HttpServletRequest request) {
		return (GET.matches(request) || HEAD.matches(request)) && !API.matches(request);
	}
}
