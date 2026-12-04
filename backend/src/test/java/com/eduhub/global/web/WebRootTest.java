package com.eduhub.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** web-root 정적 파일 서빙: SPA 대체, 캐시 헤더, 경로 탈출 (D-56). */
@SpringBootTest
@AutoConfigureMockMvc
class WebRootTest {

	private static final String INDEX = "<html><div id=\"root\"></div></html>";
	private static final String SECRET = "TOP-SECRET-OUTSIDE-WEB-ROOT";
	private static final String IMMUTABLE = "public, max-age=31536000, immutable";

	/** DynamicPropertySource가 쓰려면 static이어야 한다. 컨텍스트가 만들어지기 전에 파일을 만든다. */
	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void 설정(DynamicPropertyRegistry registry) throws Exception {
		Path webRoot = tempDir.resolve("web");
		write(webRoot.resolve("index.html"), INDEX);
		write(webRoot.resolve("assets/a-1234.js"), "a");
		write(webRoot.resolve("mfe/course/remoteEntry.js"), "remote");
		write(webRoot.resolve("mfe/course/assets/b-5678.js"), "b");
		write(webRoot.resolve("changing.txt"), "v1");
		write(tempDir.resolve("secret.txt"), SECRET);
		registry.add("eduhub.web-root", webRoot::toString);
	}

	private static void write(Path file, String text) throws Exception {
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);
	}

	@Autowired
	MockMvc mockMvc;

	@Test
	void 루트는_index_html이고_no_cache이다() throws Exception {
		mockMvc.perform(get("/"))
				.andExpect(status().isOk())
				.andExpect(content().string(INDEX))
				.andExpect(header().string("Cache-Control", "no-cache"));
	}

	@Test
	void SPA_경로는_index_html이고_no_cache이다() throws Exception {
		for (String path : new String[] {"/courses", "/admin/courses"}) {
			mockMvc.perform(get(path))
					.andExpect(status().isOk())
					.andExpect(content().string(INDEX))
					.andExpect(header().string("Cache-Control", "no-cache"));
		}
	}

	@Test
	void assets_파일은_immutable이다() throws Exception {
		for (String path : new String[] {"/assets/a-1234.js", "/mfe/course/assets/b-5678.js"}) {
			mockMvc.perform(get(path))
					.andExpect(status().isOk())
					.andExpect(header().string("Cache-Control", IMMUTABLE));
		}
	}

	@Test
	void remoteEntry_js는_no_cache이다() throws Exception {
		mockMvc.perform(get("/mfe/course/remoteEntry.js"))
				.andExpect(status().isOk())
				.andExpect(content().string("remote"))
				.andExpect(header().string("Cache-Control", "no-cache"));
	}

	@Test
	void mfe_아래와_점이_있는_없는_파일은_404이다() throws Exception {
		for (String path : new String[] {"/mfe/course/none.js", "/mfe/course/x", "/x.js"}) {
			mockMvc.perform(get(path)).andExpect(status().isNotFound());
		}
	}

	@Test
	void 없는_assets_경로는_immutable이_아니다() throws Exception {
		mockMvc.perform(get("/assets/none"))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", "no-cache"));
		mockMvc.perform(get("/assets/none.js"))
				.andExpect(status().isNotFound())
				.andExpect(header().string("Cache-Control", "no-cache"));
	}

	@Test
	void 디렉터리_경로는_파일로_취급하지_않는다() throws Exception {
		mockMvc.perform(get("/mfe/course/")).andExpect(status().isNotFound());
	}

	@Test
	void 없는_api_경로는_index_html이_아니다() throws Exception {
		for (String path : new String[] {"/api/v1/none", "/api/none"}) {
			MvcResult result = mockMvc.perform(get(path)).andReturn();
			assertThat(result.getResponse().getStatus()).isIn(401, 404);
			assertThat(result.getResponse().getContentAsString()).doesNotContain("id=\"root\"");
			assertThat(result.getResponse().getContentAsString()).contains("\"code\"");
		}
	}

	@Test
	void api_응답에는_정적_캐시_헤더가_붙지_않는다() throws Exception {
		MvcResult result = mockMvc.perform(get("/api/v1/health")).andExpect(status().isOk()).andReturn();
		assertThat(result.getResponse().getHeader("Cache-Control")).isNotEqualTo("no-cache").isNotEqualTo(IMMUTABLE);
	}

	@Test
	void 경로_탈출은_200이_아니고_밖의_파일_내용이_나오지_않는다() throws Exception {
		for (String path : new String[] {"/..%2fsecret.txt", "/%2e%2e/secret.txt", "/..%2f..%2fwindows/win.ini",
				"/mfe/..%2f..%2fsecret.txt", "/%2e%2e%2fsecret.txt"}) {
			MvcResult result = mockMvc.perform(get(path)).andReturn();
			// 방화벽(400)이나 리소스 처리기(404)가 막는다. 어느 쪽이든 200이 아니고 내용이 없다
			assertThat(result.getResponse().getStatus()).isIn(400, 404);
			assertThat(result.getResponse().getContentAsString()).doesNotContain(SECRET);
		}
	}

	@Test
	void POST는_200이_아니다() throws Exception {
		MvcResult result = mockMvc.perform(post("/courses")).andReturn();
		assertThat(result.getResponse().getStatus()).isNotEqualTo(200);
	}

	@Test
	void 만료되거나_위조된_인증_쿠키가_있어도_SPA_경로는_200이다() throws Exception {
		mockMvc.perform(get("/courses").cookie(new Cookie("EDUHUB_AT", "forged.token.value")))
				.andExpect(status().isOk())
				.andExpect(content().string(INDEX));
	}

	@Test
	void HEAD_요청은_본문_없이_200이다() throws Exception {
		for (String path : new String[] {"/", "/courses"}) {
			mockMvc.perform(head(path))
					.andExpect(status().isOk())
					.andExpect(header().string("Cache-Control", "no-cache"))
					.andExpect(content().string(""));
		}
	}

	@Test
	void 경로로_쓸_수_없는_문자가_있어도_500이_아니다() throws Exception {
		for (String path : new String[] {"/assets/a:b", "/a%3Fb", "/assets/a%3Fb", "/assets/a%22b", "/assets/a%3Cb",
				"/assets/a%3Eb", "/assets/a%7Cb", "/a:b"}) {
			MvcResult result = mockMvc.perform(get(path)).andReturn();
			assertThat(result.getResponse().getStatus()).as(path).isIn(200, 400, 404);
			assertThat(result.getResponse().getContentAsString()).doesNotContain(SECRET);
		}
		assertThat(mockMvc.perform(get("/assets/a:b.js")).andReturn().getResponse().getStatus()).isIn(400, 404);
		assertThat(mockMvc.perform(get("/assets/a%3Fb.js")).andReturn().getResponse().getStatus()).isIn(400, 404);
	}

	@Test
	void 요청_사이에_파일_내용을_바꾸면_새_내용이_나온다() throws Exception {
		Path file = tempDir.resolve("web/changing.txt");
		mockMvc.perform(get("/changing.txt")).andExpect(content().string("v1"));
		try {
			Files.writeString(file, "v2-longer", StandardCharsets.UTF_8);
			mockMvc.perform(get("/changing.txt")).andExpect(content().string("v2-longer"));
		} finally {
			Files.writeString(file, "v1", StandardCharsets.UTF_8);
		}
	}

	@Test
	void If_Modified_Since가_미래여도_304가_아니고_Last_Modified가_없다() throws Exception {
		// 롤백으로 더 오래된 빌드가 되어도 브라우저가 304로 새 파일을 계속 쓰면 안 된다
		for (String path : new String[] {"/courses", "/mfe/course/remoteEntry.js", "/assets/a-1234.js"}) {
			MvcResult result = mockMvc.perform(get(path).header("If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT"))
					.andExpect(status().isOk())
					.andReturn();
			assertThat(result.getResponse().getContentAsString()).as(path).isNotEmpty();
			assertThat(result.getResponse().getHeader("Last-Modified")).as(path).isNull();
		}
	}

	@Test
	void Boot_기본_정적_리소스가_아니라_web_root가_처리한다() throws Exception {
		// classpath의 application.yml 같은 파일이 노출되면 안 된다
		mockMvc.perform(get("/application.yml")).andExpect(status().isNotFound());
	}
}
