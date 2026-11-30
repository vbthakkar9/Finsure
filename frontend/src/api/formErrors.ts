import type { FieldValues, Path, UseFormSetError } from 'react-hook-form';
import { ApiError } from './client';

/**
 * Shows server-side field errors (validation failures and business rules that name a field,
 * such as DUPLICATE_BARCODE or PRICE_RULE) next to the matching form inputs. Returns true when
 * at least one error was placed on a field the form knows; otherwise the caller shows the
 * general error message.
 */
export function applyServerErrors<T extends FieldValues>(
  error: unknown,
  setError: UseFormSetError<T>,
  knownFields: readonly string[],
): boolean {
  if (!(error instanceof ApiError) || error.fieldErrors.length === 0) return false;
  let placed = false;
  for (const fe of error.fieldErrors) {
    if (knownFields.includes(fe.field)) {
      setError(fe.field as Path<T>, { type: 'server', message: fe.message }, { shouldFocus: !placed });
      placed = true;
    }
  }
  return placed;
}
