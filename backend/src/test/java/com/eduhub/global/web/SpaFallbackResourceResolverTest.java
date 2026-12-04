package com.eduhub.global.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;

/** 리졸버를 직접 호출해 방화벽에 기대지 않고 경로 탈출을 막는지 확인한다 (D-56). */
class SpaFallbackResourceResolverTest {

	@TempDir
	Path tempDir;

	List<Resource> locations;
	SpaFallbackResourceResolver resolver = new SpaFallbackResourceResolver();

	@BeforeEach
	void 준비() throws Exception {
		Path webRoot = tempDir.resolve("web");
		Files.createDirectories(webRoot.resolve("mfe"));
		Files.writeString(webRoot.resolve("index.html"), "index");
		Files.writeString(tempDir.resolve("secret.txt"), "secret");
		String uri = webRoot.toUri().toString();
		locations = List.of(new UrlResource(uri.endsWith("/") ? uri : uri + "/"));
	}

	private Resource resolve(String path) {
		return resolver.resolveResourceInternal(null, path, locations, null);
	}

	@Test
	void 경로_탈출_입력은_null이다() {
		for (String path : new String[] {"../secret.txt", "..\secret.txt", "%2e%2e/secret.txt", "../x", "a/../../x",
				"C:/Windows/win.ini", "C:\\Windows\\win.ini", "//host/share", "\\\\host\\share", "mfe/../../secret.txt"}) {
			assertThat(resolve(path)).as(path).isNull();
		}
	}

	@Test
	void 파일이_있으면_그_파일이고_SPA_경로는_index_html이다() throws Exception {
		assertThat(resolve("index.html").getFilename()).isEqualTo("index.html");
		assertThat(resolve("courses").getFilename()).isEqualTo("index.html");
		assertThat(resolve("admin/courses").getFilename()).isEqualTo("index.html");
	}

	@Test
	void api와_mfe_아래_없는_경로와_점이_있는_없는_파일은_null이다() {
		for (String path : new String[] {"api/v1/none", "api", "mfe/course/x", "mfe", "x.js", "mfe/course/"}) {
			assertThat(resolve(path)).as(path).isNull();
		}
	}

	@Test
	void 경로로_쓸_수_없는_문자는_null이다() {
		for (String path : new String[] {"assets/a:b", "a?b", "a\"b", "a<b", "a>b", "a|b"}) {
			assertThat(resolve(path)).as(path).isNull();
		}
	}
}
