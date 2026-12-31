/**
 * 하루 목표(R1, 1~5문제)를 칸으로 그리고 센 만큼 채운다. 목표를 넘긴 풀이는 칸을 늘리지 않는다.
 * 꾸밈이라 읽기 도구에는 감춘다. 같은 내용의 글자("1/2문제")가 늘 옆에 있어야 한다.
 */
export function GoalCells({ solved, goal, large = false }: { solved: number; goal: number; large?: boolean }) {
  return (
    <span className={large ? 'goal-cells goal-cells-large' : 'goal-cells'} aria-hidden="true">
      {Array.from({ length: goal }, (_, index) => (
        <span key={index} className={index < solved ? 'goal-cell goal-cell-filled' : 'goal-cell'} />
      ))}
    </span>
  );
}
