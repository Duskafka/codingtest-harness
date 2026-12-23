/** 달(yyyy-MM)에서 몇 달 앞뒤의 달. */
export function addMonths(month: string, months: number): string {
  const [year = 0, number = 1] = month.split('-').map(Number);
  return new Date(Date.UTC(year, number - 1 + months, 1)).toISOString().slice(0, 7);
}

/** 달(yyyy-MM)을 "2026년 12월"로. */
export function formatMonth(month: string): string {
  const [year, number] = month.split('-').map(Number);
  return `${String(year)}년 ${String(number)}월`;
}

/** 날들을 월요일부터 시작하는 주로 나눈다. 첫 주의 앞과 마지막 주의 뒤는 null로 채운다. 날짜만 있는 값이라 UTC로 센다. */
export function weeksOf<T extends { studyDay: string }>(days: readonly T[]): (T | null)[][] {
  const first = days[0];
  if (first === undefined) {
    return [];
  }
  const leading = (new Date(`${first.studyDay}T00:00:00Z`).getUTCDay() + 6) % 7;
  const cells: (T | null)[] = [...Array<null>(leading).fill(null), ...days];
  while (cells.length % 7 !== 0) {
    cells.push(null);
  }
  return Array.from({ length: cells.length / 7 }, (_, week) => cells.slice(week * 7, week * 7 + 7));
}
