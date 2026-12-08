package com.eduhub.course.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * local 프로필의 초기 데이터(과정 3개: 개발 2, 리더십 1)를 사용한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CourseControllerTest {

	@Autowired
	MockMvc mockMvc;

	@Test
	void 과정_목록은_로그인_없이_페이지_형식으로_조회된다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content.length()").value(2))
				.andExpect(jsonPath("$.size").value(2))
				.andExpect(jsonPath("$.totalElements").value(3));
	}

	@Test
	void 분류로_검색할_수_있다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("category", "개발"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(2));
	}

	@Test
	void 제목과_분류를_함께_검색할_수_있다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("keyword", "스프링").param("category", "개발"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].title").value("스프링 부트 입문"))
				.andExpect(jsonPath("$.content[0].sessionCount").value(1));
	}

	@Test
	void 상태로_검색할_수_있다() throws Exception {
		long javaId = findCourseId("자바 기초");
		String token = adminToken();
		mockMvc.perform(post("/api/v1/courses/{id}/close", javaId)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isNoContent());

		mockMvc.perform(get("/api/v1/courses").param("status", "CLOSED"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].id").value(javaId))
				.andExpect(jsonPath("$.content[0].status").value("CLOSED"));
		mockMvc.perform(get("/api/v1/courses").param("status", "OPEN"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(2))
				.andExpect(jsonPath("$.content[?(@.id == %d)]".formatted(javaId)).isEmpty());
		mockMvc.perform(get("/api/v1/courses"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(3));
	}

	@Test
	void 허용하지_않은_정렬_속성은_400_G001이다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("sort", "description,asc"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
		mockMvc.perform(get("/api/v1/courses").param("sort", "password"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 허용한_정렬_속성으로는_정렬된다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("sort", "title,asc"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(3));
	}

	@Test
	void 검색어가_100자를_넘으면_400_G001이다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("keyword", "가".repeat(101)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 검색어의_퍼센트와_밑줄은_와일드카드가_아니라_글자로_찾는다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("keyword", "%"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(0));
		mockMvc.perform(get("/api/v1/courses").param("keyword", "_"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(0));
	}

	@Test
	void 잘못된_상태_값은_400_G001이다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("status", "WRONG"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 목록의_회차_수는_과정별로_집계된다() throws Exception {
		mockMvc.perform(get("/api/v1/courses").param("keyword", "자바 기초"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content[0].sessionCount").value(2));
	}

	@Test
	void 과정_상세는_회차의_장소와_남은_자리를_포함한다() throws Exception {
		long javaId = findCourseId("자바 기초");

		mockMvc.perform(get("/api/v1/courses/{id}", javaId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.category").value("개발"))
				.andExpect(jsonPath("$.sessions.length()").value(2))
				.andExpect(jsonPath("$.sessions[0].sessionNo").value(1))
				.andExpect(jsonPath("$.sessions[0].location").value("본사 3층 교육장"))
				.andExpect(jsonPath("$.sessions[0].capacity").value(30))
				.andExpect(jsonPath("$.sessions[0].remainingSeats").value(30));
	}

	@Test
	void 없는_과정은_공통_오류_형식의_404를_돌려준다() throws Exception {
		mockMvc.perform(get("/api/v1/courses/99999"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("C001"))
				.andExpect(jsonPath("$.message").exists())
				.andExpect(jsonPath("$.timestamp").exists());
	}

	@Test
	void local에서는_Swagger_문서가_열린다() throws Exception {
		mockMvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.info.title").value("EduHub API"));
	}

	private String adminToken() throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"admin@eduhub.local\", \"password\": \"local-admin-only\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	private long findCourseId(String title) throws Exception {
		String body = mockMvc.perform(get("/api/v1/courses").param("keyword", title))
				.andReturn().getResponse().getContentAsString();
		return JsonPath.<Number>read(body, "$.content[0].id").longValue();
	}
}
