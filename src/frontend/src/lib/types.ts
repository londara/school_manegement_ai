// req: API §2 (IDs are strings), API-AUTH-08, API-USR-*, API-SCH-*, API-LOC-*, API-REF-*

export type Role = { code: string; nameKh: string; nameEn: string; scopeType: string; scopeId: string | null };

export type Me = {
  id: string;
  username: string;
  displayName: string;
  phone: string | null;
  email: string | null;
  preferredLanguage: "km" | "en";
  mustChangePassword: boolean;
  roles: Role[];
  permissions: string[];
};

export type Page<T> = { items: T[]; page: { limit: number; nextCursor: string | null; hasMore: boolean } };

export type Place = { id: string; parentId: string | null; code: string; nameKh: string; nameEn: string };
export type Level = { id: string; code: string; nameKh: string; nameEn: string; firstGrade: number; lastGrade: number };
export type Grade = { id: string; levelId: string; nameKh: string; nameEn: string };

export type SchoolRow = {
  id: string;
  emisCode: string | null;
  nameKh: string;
  nameEn: string | null;
  districtId: string;
  provinceId: string;
  active: boolean;
};

export type School = SchoolRow & {
  communeId: string | null;
  village: string | null;
  phone: string | null;
  email: string | null;
  levelIds: string[];
  version: number;
};

export type UserRow = {
  id: string;
  username: string;
  displayName: string;
  phoneMasked: string | null;
  active: boolean;
  locked: boolean;
};

export type UserRole = { userRoleId: string; roleCode: string; scopeType: string; scopeId: string | null };

export type UserDetail = {
  id: string;
  username: string;
  displayName: string;
  phone: string | null;
  email: string | null;
  preferredLanguage: string;
  active: boolean;
  locked: boolean;
  mustChangePassword: boolean;
  lastLoginAt: string | null;
  version: number;
  roles: UserRole[];
};

export type WithPassword = { user: UserDetail; temporaryPassword: string };

export type RoleItem = {
  id: string;
  code: string;
  nameKh: string;
  nameEn: string;
  scopeType: string;
  rank: number;
  permissions: string[];
};

export type PermissionItem = { id: string; code: string; description: string };

export type SessionItem = {
  id: string;
  deviceName: string;
  ipAddress: string | null;
  createdAt: string;
  lastUsedAt: string | null;
  current: boolean;
};

// ---------------------------------------------------------------------------------------------
// Sprint 2 — calendar, curriculum, staff, students, classes, jobs (API-CAL, API-CUR, API-STF, API-STU, API-CLS)
// ---------------------------------------------------------------------------------------------

export type Track = { id: string; code: string; nameKh: string; nameEn: string };

export type AcademicYear = { id: string; name: string; startDate: string; endDate: string; current: boolean };
export type Semester = { id: string; number: number; startDate: string; endDate: string };
export type PeriodType = "MONTHLY_TEST" | "SEMESTER_EXAM";
export type AssessmentPeriod = {
  id: string;
  semesterId: string;
  periodType: PeriodType;
  month: number | null;
  nameKh: string;
  nameEn: string;
  sortOrder: number;
  locked: boolean;
};
export type YearCalendar = { semesters: Semester[]; periods: AssessmentPeriod[] };

export type Subject = { id: string; code: string; nameKh: string; nameEn: string; active: boolean; version: number };
export type CurriculumItem = {
  subjectId: string;
  subjectCode: string;
  nameKh: string;
  nameEn: string;
  maxScore: number;
  coefficient: number;
  hoursPerWeek: number | null;
  countedInAverage: boolean;
  sortOrder: number;
};
export type Curriculum = { academicYearId: string; gradeId: number; trackId: string | null; items: CurriculumItem[] };
export type MentionBand = {
  minPercent: number;
  maxPercent: number;
  mentionKh: string;
  mentionEn: string;
  letterGrade: string;
  passing: boolean;
};
export type MentionBands = { academicYearId: string; levelId: number; items: MentionBand[] };

export type Position = "DIRECTOR" | "DEPUTY_DIRECTOR" | "TEACHER" | "ADMIN_STAFF" | "LIBRARIAN" | "OTHER";
export type StaffRow = {
  assignmentId: string;
  staffId: string;
  staffCode: string | null;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F" | null;
  position: Position;
  startDate: string;
  hasLogin: boolean;
};
export type StaffAssignment = {
  id: string;
  schoolId: string;
  schoolName: string;
  position: Position;
  startDate: string;
  endDate: string | null;
};
export type Staff = {
  id: string;
  staffCode: string | null;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F" | null;
  dateOfBirth: string | null;
  phone: string | null;
  qualification: string | null;
  registeredSchoolId: string;
  userId: string | null;
  version: number;
  assignments: StaffAssignment[];
};
export type StaffCreated = { staff: Staff; temporaryPassword: string | null };

export type Sensitive = {
  ethnicity: string | null;
  hasDisability: boolean | null;
  disabilityNote: string | null;
  isIdPoor: boolean | null;
  idPoorLevel: 1 | 2 | null;
  idPoorNumber: string | null;
};
export type StudentRow = {
  id: string;
  studentCode: string;
  temporary: boolean;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F";
  dateOfBirth: string;
  classId: string | null;
  className: string | null;
  gradeId: number | null;
};
export type Student = {
  id: string;
  studentCode: string;
  temporary: boolean;
  schoolId: string;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F";
  dateOfBirth: string;
  placeOfBirth: string | null;
  communeId: string | null;
  village: string | null;
  addressDetail: string | null;
  classId: string | null;
  className: string | null;
  gradeId: number | null;
  sensitiveVisible: boolean;
  sensitive: Sensitive | null;
  codeChanges: { oldCode: string; newCode: string; changedAt: string }[];
  version: number;
};
export type Relationship = "FATHER" | "MOTHER" | "GRANDPARENT" | "SIBLING" | "GUARDIAN" | "OTHER";
export type Guardian = {
  id: string;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F" | null;
  phone: string | null;
  occupation: string | null;
  relationship: Relationship;
  primary: boolean;
  hasLogin: boolean;
  version: number;
};

export type Shift = "MORNING" | "AFTERNOON" | "FULL_DAY";
export type ClassRow = {
  id: string;
  name: string;
  gradeId: number;
  trackId: string | null;
  shift: Shift;
  homeroomId: string | null;
  homeroomName: string | null;
  room: string | null;
  students: number;
};
export type ClassList = { academicYearId: string; items: ClassRow[] };
export type ClassDetail = {
  id: string;
  schoolId: string;
  academicYearId: string;
  name: string;
  gradeId: number;
  trackId: string | null;
  shift: Shift;
  homeroomId: string | null;
  homeroomName: string | null;
  room: string | null;
  students: number;
  girls: number;
  version: number;
};
export type ClassStudent = {
  enrollmentId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F";
  dateOfBirth: string;
  repeater: boolean;
  version: number;
};
export type SubjectTeacher = {
  subjectId: string;
  subjectCode: string;
  nameKh: string;
  nameEn: string;
  staffId: string | null;
  staffName: string | null;
};
export type TeachingClass = {
  classId: string;
  className: string;
  gradeId: number;
  schoolId: string;
  homeroom: boolean;
  students: number;
  subjects: { subjectId: string; nameKh: string; nameEn: string }[];
};
export type TeacherHome = { academicYearId: string; classes: TeachingClass[] };

export type JobStatus = "QUEUED" | "RUNNING" | "SUCCEEDED" | "FAILED";
export type Job = {
  id: string;
  type: string;
  status: JobStatus;
  progress: number;
  progressMessage: string | null;
  result: Record<string, unknown> | null;
  resultFileId: string | null;
  error: { code: string; message: string } | null;
  createdAt: string;
  finishedAt: string | null;
};
export type StoredFile = { id: string; fileName: string; contentType: string; sizeBytes: number; purpose: string };

// ---- Attendance (API-ATT-01..05, API-CAL-08/09) ----

export type AttendanceStatus = "PRESENT" | "LATE" | "ABSENT_PERMISSION" | "ABSENT_NO_PERMISSION";

export type SheetRow = {
  enrollmentId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: string;
  status: AttendanceStatus;
  note: string | null;
};

export type AttendanceTotals = {
  students: number;
  present: number;
  late: number;
  absentPermission: number;
  absentNoPermission: number;
};

export type AttendanceSheet = {
  classId: string;
  className: string;
  date: string;
  schoolDay: boolean;
  taken: boolean;
  version: number | null;
  takenAt: string | null;
  updatedAt: string | null;
  editable: boolean;
  /** Catalog code saying why the caller may not save now (null when editable). */
  notEditable: string | null;
  students: SheetRow[];
  totals: AttendanceTotals;
};

export type DailyClass = {
  classId: string;
  className: string;
  gradeId: number;
  students: number;
  taken: boolean;
  takenAt: string | null;
  late: number;
  absentPermission: number;
  absentNoPermission: number;
};

export type DailyStatus = {
  schoolId: string;
  date: string;
  schoolDay: boolean;
  classes: DailyClass[];
  taken: number;
  notTaken: number;
  absent: number;
  late: number;
};

export type MonthRow = {
  enrollmentId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  late: number;
  absentPermission: number;
  absentNoPermission: number;
};

export type MonthSummary = { classId: string; month: string; schoolDays: number; daysTaken: number; students: MonthRow[] };

export type Holiday = { id: string; date: string; nameKh: string; nameEn: string };

/** School week (ISO days 1 = Monday … 7 = Sunday) and national holidays. */
export type SchoolCalendar = { weekDays: number[]; holidays: Holiday[] };

// ---- Scores (API-SCO-01..03, API-CAL-06/07, API-RES-01..03) ----

export type ScoreRow = {
  enrollmentId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: string;
  score: number | null;
  isAbsent: boolean;
};

/** One class's sheet for one test period and subject. */
export type ScoreSheet = {
  classId: string;
  className: string;
  gradeId: number;
  periodId: string;
  periodNameKh: string;
  periodNameEn: string;
  subjectId: string;
  subjectCode: string;
  subjectNameKh: string;
  subjectNameEn: string;
  maxScore: number;
  decimals: number;
  locked: boolean;
  version: number | null;
  enteredAt: string | null;
  updatedAt: string | null;
  editable: boolean;
  notEditable: string | null;
  students: ScoreRow[];
  entered: number;
  absent: number;
};

export type SubjectStatus = {
  subjectId: string;
  subjectCode: string;
  subjectNameKh: string;
  subjectNameEn: string;
  maxScore: number;
  coefficient: number;
  countedInAverage: boolean;
  entered: number;
  absent: number;
  missing: number;
  complete: boolean;
  updatedAt: string | null;
};

/** Which subjects of a class have every score of a period. */
export type ScoreOverview = {
  classId: string;
  className: string;
  periodId: string;
  locked: boolean;
  students: number;
  subjects: SubjectStatus[];
  completeSubjects: number;
};

export type ClassScoreStatus = {
  classId: string;
  className: string;
  gradeId: number;
  students: number;
  subjects: number;
  completeSubjects: number;
  complete: boolean;
};

/** Which classes of a school have every score of a period (API-SCO-03b). */
export type SchoolScoreOverview = {
  schoolId: string;
  periodId: string;
  locked: boolean;
  classes: ClassScoreStatus[];
  completeClasses: number;
};

export type PeriodLock = { periodId: string; schoolId: string; locked: boolean; lockedAt: string | null; lockedBy: string | null };

export type ResultType = "PERIOD" | "SEMESTER" | "YEAR";

export type RankRow = {
  rank: number;
  classSize: number;
  enrollmentId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: string;
  total: number;
  average: number;
  percent: number;
  mentionKh: string | null;
  mentionEn: string | null;
  letterGrade: string | null;
  passing: boolean | null;
};

/** Ranking list of a class (API-RES-03). */
export type RankingList = {
  classId: string;
  className: string;
  resultType: ResultType;
  periodId: string | null;
  semesterId: string | null;
  calculatedAt: string | null;
  rows: RankRow[];
};
