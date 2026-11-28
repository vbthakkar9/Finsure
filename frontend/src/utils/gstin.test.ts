import { describe, expect, it } from 'vitest';
import { isValidGstin } from './gstin';

describe('isValidGstin', () => {
  it('accepts a GSTIN with the correct check digit', () => {
    expect(isValidGstin('27AAPFU0939F1ZV')).toBe(true);
  });
  it('rejects a wrong check digit or format', () => {
    expect(isValidGstin('27AAPFU0939F1ZW')).toBe(false);
    expect(isValidGstin('27AAPFU0939F1Z')).toBe(false);
    expect(isValidGstin('27aapfu0939f1zv')).toBe(false);
  });
});
