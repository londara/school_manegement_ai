/**
 * 공통 기능: 오류, 다국어, 크메르 숫자, 보안, 캐시.
 * Shared features: errors, i18n, Khmer digits, security, cache.
 *
 * <p>Layers: {@code api} (controllers) → {@code application} (transactions, permission checks, audit)
 * → {@code domain} → {@code infrastructure} (repositories, adapters). See architecture-overview §4.
 */
// req: NFR-USE-01/05, NFR-SEC-LOG
package kh.sms.shared;
