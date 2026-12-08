package com.eduhub.course.controller;

import com.eduhub.course.domain.CourseStatus;
import com.eduhub.course.dto.CourseDetailResponse;
import com.eduhub.course.dto.CourseSummaryResponse;
import com.eduhub.course.service.CourseService;
import com.eduhub.global.common.PageResponse;
import com.eduhub.global.error.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Set;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import jakarta.validation.constraints.Size;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 과정 조회 (FR-01, FR-02). 로그인 없이 호출할 수 있다 (D-22).
 */
@Tag(name = "Course", description = "교육과정 조회·관리")
@RestController
@RequestMapping("/api/v1/courses")
public class CourseController {

	/** 정렬할 수 있는 속성. 그 밖의 속성은 400 G001이다 (NFR-03, D-66). */
	static final Set<String> SORTABLE = Set.of("id", "title", "category", "status");

	private final CourseService courseService;

	public CourseController(CourseService courseService) {
		this.courseService = courseService;
	}

	@Operation(summary = "과정 목록 조회", description = "제목(keyword, 부분 일치)·분류(category, 정확히 일치), 상태(status, OPEN·CLOSED, 생략하면 전체)로 검색하고 페이지 단위로 조회한다 (page는 0부터)")
	@GetMapping
	public PageResponse<CourseSummaryResponse> getCourses(
			@RequestParam(required = false) @Size(max = 100) String keyword,
			@RequestParam(required = false) @Size(max = 50) String category,
			@RequestParam(required = false) CourseStatus status,
			@ParameterObject @PageableDefault(size = 10, sort = "id", direction = Sort.Direction.DESC) Pageable pageable) {
		if (pageable.getSort().stream().anyMatch(order -> !SORTABLE.contains(order.getProperty()))) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		return PageResponse.from(courseService.getCourses(keyword, category, status, pageable));
	}

	@Operation(summary = "과정 상세 조회", description = "회차별 일정·장소·정원·남은 자리를 함께 돌려준다")
	@ApiResponse(responseCode = "200", description = "조회 성공")
	@ApiResponse(responseCode = "404", description = "과정이 없음",
			content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	@GetMapping("/{courseId}")
	public CourseDetailResponse getCourse(@PathVariable Long courseId) {
		return courseService.getCourse(courseId);
	}
}
