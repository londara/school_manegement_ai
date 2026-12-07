// req: FR-AUTH-003, BR-054 — client-side checks that mirror the backend (the backend stays the authority).

/** Same as the backend default (app.security.password.min-length). */
export const PASSWORD_MIN = 8;

/** Phone: digits, spaces and +, 6–20 characters (backend @Pattern). */
export const PHONE_PATTERN = /^[+0-9 ]{6,20}$/;

/** Username: letters, digits, dot, dash, underscore; 3–100 characters. */
export const USERNAME_PATTERN = /^[A-Za-z0-9._-]{3,100}$/;
