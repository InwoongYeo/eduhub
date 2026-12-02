# frontend

- UI 컴포넌트는 MUI를 사용한다.
- API 호출은 OpenAPI 스펙에서 생성한 Axios 클라이언트를 쓴다 (NFR-04).
- 서버 데이터 조회는 커스텀 훅(`src/hooks/useXxx.ts`)으로 감싸고, 화면 컴포넌트는 API를 직접 부르지 않는다.
- 페이지 번호는 API와 화면 모두 0부터. 화면 표시만 +1
- 앱은 `apps/course-mfe`(과정 조회·관리, 회차 명단·수료 D-48)와 `apps/enrollment-mfe`(임직원 신청, D-47) 두 개. 생성 클라이언트 인스턴스는 앱마다 `src/api/` 한 파일에서만 만든다
- 앱 사이에 겹치는 코드(오류 해석, 토큰 보관, 확인 대화상자)는 지금은 복사한다. 공용 패키지는 shell 연결·인증 재설계 때 만든다 (D-47)
- enrollment-mfe의 버튼·상태 표시 규칙은 `src/domain/enrollmentView.ts` 순수 함수에만 둔다. 화면에서 규칙을 다시 만들지 않는다
