const ALLOWED = /^[A-Za-z0-9-]{4,64}$/;

/** GS1 check digit of the digits before it (weights 3 and 1 from the right). */
export function gs1CheckDigit(digits: string): number {
  let sum = 0;
  let weight = 3;
  for (let i = digits.length - 1; i >= 0; i--) {
    sum += Number(digits[i]) * weight;
    weight = weight === 3 ? 1 : 3;
  }
  return (10 - (sum % 10)) % 10;
}

/**
 * Same rule as the server: 4-64 letters, digits or '-'; numeric codes of 8, 12 or 13 digits
 * (EAN-8, UPC-A, EAN-13) need a valid check digit.
 */
export function isValidBarcode(value: string): boolean {
  if (!ALLOWED.test(value)) return false;
  if (/^\d+$/.test(value) && [8, 12, 13].includes(value.length)) {
    return Number(value[value.length - 1]) === gs1CheckDigit(value.slice(0, -1));
  }
  return true;
}
