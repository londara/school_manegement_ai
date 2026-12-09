/**
 * 보호자·학생 셀프서비스 모듈.
 * Parent and student self-service ({@code /me/children}, {@code /me/student}, API-PAR): a parent sees only their
 * own children, a student only themselves, and results only once published (BR-039, BR-051). Phone-first and
 * high traffic in report book week: small answers, cached where it helps, ETag / 304.
 *
 * <p>Layers: {@code api} (controllers) → {@code application} (access checks, queries).
 */
// req: FR-PAR-002, FR-PAR-003, API-PAR-01..05
package kh.sms.family;
