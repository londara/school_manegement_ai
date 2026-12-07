/**
 * 인증·세션·역할·권한 범위 모듈.
 * Authentication, sessions, roles and scopes module.
 *
 * <p>Layers: {@code api} (controllers) → {@code application} (transactions, permission checks, audit)
 * → {@code domain} → {@code infrastructure} (repositories, adapters). See architecture-overview §4.
 */
// req: FR-AUTH-*, FR-ADM-002/003 — ADR-006
package kh.sms.auth;
