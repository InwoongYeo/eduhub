package com.eduhub.global.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** eduhub.web-root가 없는 기본 설정에서는 정적 파일 서빙이 꺼져 있다 (D-56). */
@SpringBootTest
@AutoConfigureMockMvc
class WebRootDisabledTest {

	@Autowired
	MockMvc mockMvc;

	@Test
	void web_root가_없으면_SPA_경로도_404이다() throws Exception {
		mockMvc.perform(get("/courses")).andExpect(status().isNotFound());
	}
}
