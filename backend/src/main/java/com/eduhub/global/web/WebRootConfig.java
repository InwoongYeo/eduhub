package com.eduhub.global.web;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.web.HttpRequestHandler;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

/**
 * eduhub.web-root 폴더의 프론트 빌드 결과를 서빙한다 (D-56). 설정이 없거나 빈 값·공백이면 꺼진다.
 * Windows 경로도 Path.toUri()로 file URL이 된다.
 *
 * 상대 경로는 작업 폴더에 따라 서빙 대상이 달라져 위험하므로 시작을 막지 않고 비활성으로 두고 경고한다
 * (잘못된 설정 하나로 API까지 내려가는 것보다 정적 파일만 404인 쪽이 안전하다).
 *
 * 가장 앞 순서(HIGHEST_PRECEDENCE)로 둔 이유: 이 클래스가 "/**" 처리기를 먼저 등록해야 Boot 기본 "/**"
 * 정적 리소스 처리기가 등록되지 않고(같은 패턴이 이미 있으면 건너뜀) web-root가 우선한다.
 * "/webjars/**"·Swagger 리소스는 더 구체적인 패턴이라 영향이 없다.
 *
 * Last-Modified는 끈다: 롤백으로 더 오래된 빌드가 되면 이미 새 빌드를 연 브라우저가 304를 받아 새 파일을 계속 쓰기 때문이다.
 */
@Configuration
@Order(Ordered.HIGHEST_PRECEDENCE)
@Conditional(WebRootCondition.class)
public class WebRootConfig implements WebMvcConfigurer {

	static final String IMMUTABLE = "public, max-age=31536000, immutable";
	static final String NO_CACHE = "no-cache";

	private static final Logger log = LoggerFactory.getLogger(WebRootConfig.class);

	/** 상대 경로라 꺼진 경우 null */
	private final Path webRoot;

	public WebRootConfig(@Value("${eduhub.web-root}") String webRoot) {
		Path path = null;
		try {
			Path configured = Path.of(webRoot.trim());
			if (configured.isAbsolute()) {
				path = configured.normalize();
				if (!Files.isDirectory(path)) {
					log.warn("eduhub.web-root 폴더가 없습니다. 배포 전까지 정적 파일 요청은 404입니다: {}", path);
				}
			} else {
				log.warn("eduhub.web-root는 절대 경로여야 합니다. 정적 파일 서빙을 끕니다: {}", webRoot);
			}
		} catch (InvalidPathException e) {
			log.warn("eduhub.web-root가 올바른 경로가 아닙니다. 정적 파일 서빙을 끕니다: {}", webRoot);
		}
		this.webRoot = path;
	}

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		if (webRoot == null) {
			return;
		}
		// 폴더가 아직 없으면 toUri()가 끝에 '/'를 붙이지 않으므로 직접 보장한다
		String location = webRoot.toUri().toString();
		if (!location.endsWith("/")) {
			location += "/";
		}
		// resourceChain(false): 캐시하지 않아 정션 교체·파일 교체가 바로 보인다
		// setUseLastModified(false): 롤백으로 더 오래된 빌드가 되면 브라우저의 If-Modified-Since가 304를 받아 새 빌드를 계속 쓰게 된다
		registry.addResourceHandler("/**")
				.addResourceLocations(location)
				.setUseLastModified(false)
				.resourceChain(false)
				.addResolver(new SpaFallbackResourceResolver());
	}

	/**
	 * "/"는 리소스 처리기가 빈 경로를 처리하지 않으므로(Spring이 null로 돌려 404) 전용 처리기로 index.html을 준다.
	 * forward 방식은 서블릿 컨테이너 밖(MockMvc)에서 실행되지 않아 쓰지 않았다.
	 * 이 매핑에는 아래 인터셉터가 적용되지 않으므로 처리기가 no-cache를 직접 넣는다.
	 */
	@Bean
	public SimpleUrlHandlerMapping webRootIndexMapping() {
		SimpleUrlHandlerMapping mapping = webRoot == null
				? new SimpleUrlHandlerMapping()
				: new SimpleUrlHandlerMapping(Map.of("/", indexHandler()));
		mapping.setOrder(1);
		return mapping;
	}

	HttpRequestHandler indexHandler() {
		return (request, response) -> {
			String method = request.getMethod();
			if (!"GET".equals(method) && !"HEAD".equals(method)) {
				response.setHeader(HttpHeaders.ALLOW, "GET, HEAD");
				response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
				return;
			}
			Path index = webRoot.resolve(SpaFallbackResourceResolver.INDEX);
			if (!Files.isRegularFile(index)) {
				response.sendError(HttpServletResponse.SC_NOT_FOUND);
				return;
			}
			byte[] body = Files.readAllBytes(index);
			response.setHeader(HttpHeaders.CACHE_CONTROL, NO_CACHE);
			response.setContentType("text/html;charset=UTF-8");
			response.setContentLength(body.length);
			if ("GET".equals(method)) {
				response.getOutputStream().write(body);
			}
		};
	}

	/**
	 * 정적 파일 처리기 응답에만 Cache-Control을 정한다. 인터셉터는 처리기 실행 전에 헤더를 넣으므로
	 * Spring Security의 CacheControlHeadersWriter(응답 커밋 때 쓰고, 이미 있으면 건너뜀)가 덮어쓰지 않는다.
	 * /api 응답은 정적 처리기를 거치지 않으므로 건드리지 않는다.
	 */
	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
				if (webRoot != null && handler instanceof ResourceHttpRequestHandler) {
					String path = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
					response.setHeader(HttpHeaders.CACHE_CONTROL, cacheControl(path == null ? "" : path));
				}
				return true;
			}
		});
	}

	/**
	 * assets 아래의 실제 파일만 immutable이다. 없는 파일(404)이나 SPA 대체(index.html)는 오래 캐시되면 안 된다.
	 * 경로로 쓸 수 없는 문자(Windows의 ':' '?' '"' 등)나 접근 오류는 기본값(no-cache)으로 처리한다.
	 */
	String cacheControl(String path) {
		if (webRoot == null || !("/" + path).contains("/assets/")) {
			return NO_CACHE;
		}
		try {
			Path file = webRoot.resolve(path.startsWith("/") ? path.substring(1) : path).normalize();
			return file.startsWith(webRoot) && Files.isRegularFile(file) ? IMMUTABLE : NO_CACHE;
		} catch (InvalidPathException | SecurityException e) {
			return NO_CACHE;
		}
	}
}
