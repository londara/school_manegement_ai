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
  /** The student has a login (grades 10–12, FR-PAR-003). */
  hasLogin: boolean;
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
  resultId: string;
  teacherComment: string | null;
};

/** Ranking list of a class (API-RES-03). */
export type RankingList = {
  classId: string;
  className: string;
  resultType: ResultType;
  periodId: string | null;
  semesterId: string | null;
  calculatedAt: string | null;
  publishedAt: string | null;
  rows: RankRow[];
};

// ---- Publishing, report books, promotion (S5: API-RES-04..09, API-CLS-09) ----

/** A class's result made visible to families (API-RES-04). */
export type Publication = {
  classId: string;
  resultType: ResultType;
  periodId: string | null;
  semesterId: string | null;
  publishedAt: string;
  publishCount: number;
  students: number;
};

export type ReportBookColumn = { periodId: string; type: string; nameKh: string; nameEn: string };
export type ReportBookMark = { score: number | null; absent: boolean };
export type ReportBookSubject = {
  subjectId: string;
  nameKh: string;
  nameEn: string;
  maxScore: number;
  coefficient: number;
  counted: boolean;
  marks: ReportBookMark[];
};

/** One student's report book data (API-RES-06). */
export type ReportBook = {
  resultId: string;
  resultType: ResultType;
  periodId: string | null;
  semesterId: string | null;
  academicYearId: string;
  academicYear: string;
  schoolId: string;
  schoolNameKh: string;
  schoolNameEn: string | null;
  classId: string;
  className: string;
  gradeId: number;
  homeroomTeacher: string | null;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: string;
  dateOfBirth: string;
  columns: ReportBookColumn[];
  subjects: ReportBookSubject[];
  total: number;
  average: number;
  percent: number;
  rank: number;
  classSize: number;
  mentionKh: string | null;
  mentionEn: string | null;
  letterGrade: string | null;
  passing: boolean | null;
  absences: { from: string; to: string; permission: number; noPermission: number; late: number };
  teacherComment: string | null;
  calculatedAt: string;
  publishedAt: string | null;
};

/** A student's report book PDF: a download link when stored, else the job making it (API-RES-09). */
export type StudentPdf = {
  status: "READY" | "PENDING";
  link: { downloadUrl: string; expiresAt: string } | null;
  jobId: string | null;
};

export type YearResult = "PROMOTED" | "REPEAT" | "GRADUATED";

/** One student in the promotion preview (API-CLS-09). */
export type PromotionStudent = {
  enrollmentId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  average: number | null;
  percent: number | null;
  suggested: YearResult | null;
  result: YearResult | null;
  done: boolean;
};

export type PromotionClass = {
  classId: string;
  className: string;
  gradeId: number;
  promotedToClassId: string | null;
  repeatToClassId: string | null;
  promoted: number;
  repeat: number;
  graduated: number;
  missing: number;
  students: PromotionStudent[];
};

export type PromotionPreview = {
  academicYearId: string;
  nextAcademicYearId: string;
  passPercent: number;
  missing: number;
  classes: PromotionClass[];
};

// ---- Parent and student self-service (API-PAR-01..05) ----

export type Placement = {
  enrollmentId: string;
  classId: string;
  className: string;
  gradeId: number;
  schoolId: string;
  schoolNameKh: string;
  schoolNameEn: string | null;
  academicYearId: string;
  status: string;
};
export type FamilyChild = {
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: string;
  placement: Placement | null;
};
export type AbsenceCounts = { permission: number; noPermission: number; late: number };
export type LatestResult = {
  resultId: string;
  resultType: ResultType;
  periodId: string | null;
  semesterId: string | null;
  nameKh: string | null;
  nameEn: string | null;
  semester: number | null;
  average: number;
  percent: number;
  rank: number;
  classSize: number;
  mentionKh: string | null;
  mentionEn: string | null;
  passing: boolean | null;
  publishedAt: string;
};
/** An announcement as shown on the parent home (API-PAR-02). */
export type AnnouncementBrief = { id: string; title: string; body: string; createdAt: string };
export type FamilySummary = {
  child: FamilyChild;
  month: string;
  absences: AbsenceCounts;
  latestResult: LatestResult | null;
  announcements: AnnouncementBrief[];
};
export type AttendanceDay = { date: string; status: "LATE" | "ABSENT_PERMISSION" | "ABSENT_NO_PERMISSION"; note: string | null };
export type AttendanceMonth = { month: string; days: AttendanceDay[]; totals: AbsenceCounts };
/** A published result in the report book list (API-RES-05 shape). */
export type ResultSummary = {
  resultId: string;
  resultType: ResultType;
  periodId: string | null;
  semesterId: string | null;
  nameKh: string | null;
  nameEn: string | null;
  semester: number | null;
  classId: string;
  className: string;
  average: number;
  percent: number;
  rank: number;
  classSize: number;
  mentionKh: string | null;
  mentionEn: string | null;
  passing: boolean | null;
  publishedAt: string | null;
};
export type StudentHome = { summary: FamilySummary; results: ResultSummary[] };

// ---- Telegram, announcements and notifications (API-COM-01..07, API-AUTH-06/07; Sprint 6) ----

export type Audience = "ALL" | "STAFF" | "PARENTS" | "STUDENTS";
export type Announcement = {
  id: string;
  schoolId: string | null;
  classId: string | null;
  className: string | null;
  districtId: string | null;
  provinceId: string | null;
  audience: Audience;
  title: string;
  body: string;
  sendTelegram: boolean;
  createdBy: string;
  createdAt: string;
  updatedAt: string | null;
  version: number;
};
export type NotificationItem = {
  id: string;
  kind: string;
  message: string;
  relatedType: string | null;
  relatedId: string | null;
  createdAt: string;
  read: boolean;
};
export type NotificationPage = { items: NotificationItem[]; unread: number; announcements: number };
/** A Telegram link code: shown once, valid 10 minutes. */
export type LinkCode = { code: string; expiresAt: string; botUsername: string | null; link: string | null };
export type LinkStatus = { linked: boolean; linkedAt: string | null; botUsername: string | null };
/** A login made by the school (API-STU-10); the temporary password is shown once. */
export type NewLogin = { userId: string; username: string; temporaryPassword: string };

// ---------------------------------------------------------------- S7-T10: transfers, history, national exams
export type TransferType = "LEVEL_CHANGE" | "MID_YEAR" | "BETWEEN_YEARS" | "FROM_OUTSIDE" | "TO_OUTSIDE";
export type TransferStatus = "REQUESTED" | "ACCEPTED" | "REJECTED" | "CANCELLED";
/** One transfer (API-TRF-02). The receiving school sees this summary only until it accepts. */
export type TransferRow = {
  id: string;
  status: TransferStatus;
  transferType: TransferType;
  reason: string;
  transferLetterNo: string | null;
  rejectReason: string | null;
  requestedAt: string;
  decidedAt: string | null;
  version: number;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F";
  dateOfBirth: string | null;
  gradeId: number | null;
  fromSchoolId: string | null;
  fromSchoolName: string | null;
  toSchoolId: string | null;
  toSchoolName: string | null;
};
export type TransferHistoryYear = {
  academicYear: string;
  gradeId: number | null;
  schoolName: string | null;
  result: string | null;
  status: string | null;
  repeater: boolean;
};
export type TransferDetail = { transfer: TransferRow; history: TransferHistoryYear[] };
export type SchoolOption = {
  id: string;
  nameKh: string;
  nameEn: string | null;
  emisCode: string | null;
  districtName: string | null;
  provinceName: string | null;
};
export type PriorResult = "PROMOTED" | "REPEAT" | "GRADUATED" | "DROPPED_OUT";
export type CertificateType = "PRIMARY_COMPLETION" | "LOWER_SECONDARY_DIPLOMA" | "UPPER_SECONDARY_DIPLOMA" | "OTHER";
/** One year of the history timeline (API-STU-11): a prior year or an enrollment. */
export type HistoryYear = {
  source: "PRIOR" | "ENROLLMENT";
  sourceId: string;
  academicYear: string;
  gradeId: number | null;
  schoolId: string | null;
  schoolName: string | null;
  className: string | null;
  status: string | null;
  result: string | null;
  repeater: boolean;
  average: string | null;
};
export type HistoryTransfer = {
  transferId: string;
  transferType: TransferType;
  status: TransferStatus;
  fromSchoolName: string | null;
  toSchoolName: string | null;
  requestedOn: string;
  decidedOn: string | null;
  transferLetterNo: string | null;
};
export type HistoryExam = {
  examResultId: string;
  examType: ExamType;
  academicYear: string;
  schoolName: string | null;
  passed: boolean;
  overallGrade: string | null;
  totalScore: string | null;
  candidateNumber: string | null;
};
export type Certificate = {
  certificateId: string;
  certificateType: CertificateType;
  academicYear: string | null;
  schoolId: string | null;
  schoolName: string | null;
  certificateNumber: string | null;
  issuedOn: string | null;
  note: string | null;
  version: number;
};
export type Timeline = {
  studentId: string;
  years: HistoryYear[];
  transfers: HistoryTransfer[];
  nationalExams: HistoryExam[];
  certificates: Certificate[];
};
export type PriorYear = {
  priorEducationId: string;
  academicYear: string;
  gradeId: number;
  schoolId: string | null;
  schoolName: string | null;
  result: PriorResult | null;
  average: string | null;
  note: string | null;
  version: number;
};
export type ExamType = "GRADE_9" | "GRADE_12";
export type ExamResult = {
  examResultId: string;
  studentId: string;
  studentCode: string;
  nameKh: string;
  nameLatin: string | null;
  gender: "M" | "F";
  academicYearId: string;
  academicYear: string;
  schoolId: string;
  schoolName: string | null;
  examType: ExamType;
  candidateNumber: string | null;
  trackId: number | null;
  totalScore: string | null;
  overallGrade: string;
  passed: boolean;
  subjectGrades: Record<string, string>;
  version: number;
};

// ---------------------------------------------------------------- S7-T11: dashboards, reports, audit
/** Counts of the nightly summary (API-RPT): totals and female for each measure. */
export type ReportTotals = {
  studentsTotal: number;
  studentsFemale: number;
  repeatersTotal: number;
  repeatersFemale: number;
  dropoutsTotal: number;
  dropoutsFemale: number;
  idPoorTotal: number;
  idPoorFemale: number;
  disabilityTotal: number;
  disabilityFemale: number;
  transferredIn: number;
  transferredOut: number;
  classes: number;
};
export type GradeTotals = { gradeId: number; totals: ReportTotals };
export type TodayFigures = {
  date: string;
  schoolDay: boolean;
  attendanceRate: string | null;
  absent: number;
  late: number;
  classesTaken: number;
  classesMissing: { classId: string; className: string; gradeId: number }[];
};
export type ScoreProgress = {
  periodId: string;
  periodNameKh: string;
  periodNameEn: string;
  classes: number;
  completeClasses: number;
  locked: boolean;
};
export type SchoolDashboard = {
  schoolId: string;
  academicYearId: string | null;
  dataAsOf: string | null;
  totals: ReportTotals;
  grades: GradeTotals[];
  today: TodayFigures | null;
  scores: ScoreProgress | null;
  todayAsOf: string | null;
};
export type AreaLevel = "NATIONAL" | "PROVINCE" | "DISTRICT" | "SCHOOL";
export type AreaRow = { id: string; nameKh: string; nameEn: string | null; totals: ReportTotals };
export type AreaDashboard = {
  level: AreaLevel;
  areaId: string | null;
  academicYearId: string | null;
  dataAsOf: string | null;
  totals: ReportTotals;
  rows: AreaRow[];
};
export type SchoolReport = {
  schoolId: string;
  schoolNameKh: string;
  emisCode: string | null;
  districtId: string;
  grades: GradeTotals[];
  totals: ReportTotals;
  dataAsOf: string | null;
};
/** One audit record (API-AUD-01/02), personal data masked by the server. */
export type AuditLog = {
  id: string;
  createdAt: string;
  userId: string | null;
  userName: string | null;
  schoolId: string | null;
  action: string;
  tableName: string;
  recordId: string | null;
  reason: string | null;
  oldData: unknown;
  newData: unknown;
};
