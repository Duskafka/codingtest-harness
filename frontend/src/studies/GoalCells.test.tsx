import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { GoalCells } from './GoalCells';

describe('하루 목표 칸', () => {
  it.each([
    [0, 2, 0],
    [1, 2, 1],
    [3, 2, 2],
  ])('%i문제를 풀고 목표가 %i문제면 %i칸을 채운다. 칸 수는 늘 목표와 같다', (solved, goal, filled) => {
    const { container } = render(<GoalCells solved={solved} goal={goal} />);

    expect(container.querySelectorAll('.goal-cell')).toHaveLength(goal);
    expect(container.querySelectorAll('.goal-cell-filled')).toHaveLength(filled);
  });

  it('같은 내용의 글자가 옆에 있어 읽기 도구에는 감춘다', () => {
    const { container } = render(<GoalCells solved={1} goal={2} />);

    expect(container.firstElementChild?.getAttribute('aria-hidden')).toBe('true');
  });
});
