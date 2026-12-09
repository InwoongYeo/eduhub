// Module Federation 원격 모듈 선언. 실제 컴포넌트는 각 앱의 노출 페이지(default export)다 (D-50)
declare module 'courseMfe/CourseCatalog' {
  import type { ComponentType } from 'react';
  const CourseCatalog: ComponentType;
  export default CourseCatalog;
}

declare module 'courseMfe/CourseAdmin' {
  import type { ComponentType } from 'react';
  const CourseAdmin: ComponentType<{ onUnauthorized: () => void }>;
  export default CourseAdmin;
}

declare module 'courseMfe/UserAdmin' {
  import type { ComponentType } from 'react';
  const UserAdmin: ComponentType<{ onUnauthorized: () => void }>;
  export default UserAdmin;
}

declare module 'enrollmentMfe/CourseSearch' {
  import type { ComponentType } from 'react';
  const CourseSearch: ComponentType<{ onAuthError: () => void }>;
  export default CourseSearch;
}

declare module 'enrollmentMfe/MyEnrollments' {
  import type { ComponentType } from 'react';
  const MyEnrollments: ComponentType<{ onAuthError: () => void }>;
  export default MyEnrollments;
}
