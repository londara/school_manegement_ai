/**
 * 성적 모듈.
 * Scores module: score sheets, per-school period locks, and (from S4-T05) result calculation.
 *
 * <p>Layers: {@code api} (controllers) → {@code application} (transactions, permission checks, audit)
 * → {@code domain} → {@code infrastructure} (repositories, adapters). See architecture-overview §4.
 */
// req: FR-SCO-*, FR-RES-*
package kh.sms.scores;
