package com.eduhub.global.web;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.PathResourceResolver;
import org.springframework.web.servlet.resource.ResourceResolverChain;

/**
 * web-root에서 파일을 찾고, 없으면 SPA 경로만 index.html로 대신한다 (D-56, 설계 3-2).
 * 경로 탈출 검사는 PathResourceResolver가 한다.
 */
public class SpaFallbackResourceResolver extends PathResourceResolver {

	static final String INDEX = "index.html";

	@Override
	protected Resource resolveResourceInternal(HttpServletRequest request, String requestPath,
			List<? extends Resource> locations, ResourceResolverChain chain) {
		Resource found;
		try {
			found = super.resolveResourceInternal(request, requestPath, locations, chain);
		} catch (IllegalArgumentException e) {
			// 경로로 쓸 수 없는 문자(Windows의 ':' 등)는 파일이 없는 것과 같다
			return null;
		}
		if (found != null || !isSpaRoute(requestPath)) {
			return found;
		}
		try {
			return getResource(INDEX, locations.isEmpty() ? null : locations.get(0));
		} catch (IOException e) {
			return null;
		}
	}

	/** api/, mfe/ 아래는 대체하지 않는다(404). 마지막 조각에 '.'이 없으면 SPA 경로다. */
	static boolean isSpaRoute(String requestPath) {
		String path = requestPath.startsWith("/") ? requestPath.substring(1) : requestPath;
		if (path.equals("api") || path.startsWith("api/") || path.equals("mfe") || path.startsWith("mfe/")) {
			return false;
		}
		// 드라이브·UNC·역슬래시·빈 조각·상위 폴더 조각은 SPA 경로가 아니다
		if (requestPath.contains("//") || path.matches("(?s).*[\\\\:%?*\"<>|].*")) {
			return false;
		}
		for (String segment : path.split("/")) {
			if (segment.equals("..")) {
				return false;
			}
		}
		String last = path.substring(path.lastIndexOf('/') + 1);
		return !last.contains(".");
	}
}
