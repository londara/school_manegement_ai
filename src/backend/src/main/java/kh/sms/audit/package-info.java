/**
 * 감사 로그 모듈.
 * Audit log module.
 *
 * <p>Layers: {@code api} (controllers) → {@code application} (transactions, permission checks, audit)
 * → {@code domain} → {@code infrastructure} (repositories, adapters). See architecture-overview §4.
 */
// req: FR-OPS-001 — ADR-005
package kh.sms.audit;
