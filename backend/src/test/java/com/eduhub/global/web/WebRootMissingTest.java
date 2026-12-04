package com.eduhub.global.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** 없는 폴더로도 기동하고 요청은 404이다 (D-56). 작업 폴더의 파일이 서빙되면 안 된다. */
@SpringBootTest(properties = "eduhub.web-root=${java.io.tmpdir}/eduhub-no-such-web-root-xyz")
@AutoConfigureMockMvc
class WebRootMissingTest {

	@Autowired
	MockMvc mockMvc;

	@Test
	void 루트와_SPA_경로와_작업_폴더_파일은_404이다() throws Exception {
		for (String path : new String[] {"/", "/courses", "/build.gradle.kts", "/resources/application.yml"}) {
			assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
		}
	}
}
