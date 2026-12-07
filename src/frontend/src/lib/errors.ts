// req: ERR-04 (decide by code, show the server's localized message), API §2.3
import type { FieldValues, Path, UseFormSetError } from "react-hook-form";
import { toast } from "sonner";
import { ApiError } from "./api";

type Translate = (key: string, values?: Record<string, string>) => string;

/** The text to show for a failed request: the server's message, or a network hint. */
export function errorText(error: unknown, t: Translate): string {
  if (error instanceof ApiError) return error.message;
  return t("common.networkError");
}

/** Shows a failed request as a toast, with the catalog code and request ID for support. */
export function toastError(error: unknown, t: Translate) {
  const description =
    error instanceof ApiError
      ? [t("common.requestCode", { code: error.code }), error.requestId].filter(Boolean).join(" · ")
      : undefined;
  toast.error(errorText(error, t), { description });
}

/**
 * Puts field problems from the server on the form fields that exist; anything else becomes a toast.
 * Returns true when at least one field got an error.
 */
export function applyServerErrors<T extends FieldValues>(
  error: unknown,
  setError: UseFormSetError<T>,
  fields: readonly string[],
  t: Translate,
): boolean {
  if (error instanceof ApiError && error.errors.length > 0) {
    const known = error.errors.filter((e) => fields.includes(e.field));
    known.forEach((e) => setError(e.field as Path<T>, { type: "server", message: e.message }));
    if (known.length === error.errors.length) return true;
  }
  toastError(error, t);
  return false;
}
