package com.eduhub.global.web;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.StringUtils;

/**
 * eduhub.web-root가 비어 있지 않을 때만 켠다. SpEL 대신 Environment를 직접 읽는다
 * (값에 작은따옴표 같은 문자가 있어도 식 해석 오류로 기동이 막히지 않게).
 */
class WebRootCondition implements Condition {

	@Override
	public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
		return StringUtils.hasText(context.getEnvironment().getProperty("eduhub.web-root"));
	}
}
