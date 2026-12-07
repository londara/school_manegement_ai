/**
 * 백그라운드 작업·아웃박스·스케줄러 모듈.
 * Background jobs, outbox and scheduler module.
 *
 * <p>Layers: {@code api} (controllers) → {@code application} (transactions, permission checks, audit)
 * → {@code domain} → {@code infrastructure} (repositories, adapters). See architecture-overview §4.
 */
// req: FR-OPS-002 — ADR-007
package kh.sms.jobs;
