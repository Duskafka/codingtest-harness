import { fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { describe, expect, it } from 'vitest';
import { studyDetail } from '../test/fixtures';
import { StudyHeader } from './StudyHeader';

function menu(props: Parameters<typeof StudyHeader>[0]) {
  render(
    <MemoryRouter>
      <StudyHeader {...props} />
    </MemoryRouter>,
  );
  return within(screen.getByRole('navigation', { name: '스터디 메뉴' }));
}

const links = (nav: ReturnType<typeof menu>) =>
  nav.getAllByRole('link').map((link) => [link.textContent, link.getAttribute('href')]);

describe('스터디 메뉴', () => {
  it('지금 화면은 링크가 아니라 현재 위치로 표시하고, 나머지 화면은 모두 링크다', () => {
    const nav = menu({ study: studyDetail(1, '알고리즘 아침반'), current: 'settlement' });

    expect(nav.getByText('정산').getAttribute('aria-current')).toBe('page');
    expect(links(nav)).toEqual([
      ['오늘 현황', '/studies/1/today'],
      ['기록', '/studies/1/stats'],
      ['기수 요약', '/studies/1/season'],
      ['이의함', '/studies/1/appeals'],
      ['스터디 정보', '/studies/1'],
      ['스터디 설정', '/studies/1/settings'],
    ]);
  });

  it('방장이 아니면 설정이 없고, 혼자 쓰기에는 이의함이 없다 (R15)', () => {
    const nav = menu({ study: studyDetail(1, '혼자', { mode: 'SOLO', myRole: 'MEMBER' }), current: 'today' });

    expect(links(nav).map(([label]) => label)).toEqual(['기록', '정산', '기수 요약', '스터디 정보']);
  });

  it('다른 멤버의 기록에서는 내 기록으로 가는 링크가 있고, 고른 것으로 둔 화면이 없다', () => {
    const nav = menu({ study: studyDetail(1, '알고리즘 아침반'), current: 'member-stats' });

    expect(nav.getByRole('link', { name: '내 기록' }).getAttribute('href')).toBe('/studies/1/stats');
    expect(nav.queryByText((_, element) => element?.hasAttribute('aria-current') ?? false)).toBeNull();
  });

  it('볼 수 없는 화면을 주소로 바로 열면 링크 없이 지금 화면으로만 나온다', () => {
    const nav = menu({ study: studyDetail(1, '알고리즘 아침반', { myRole: 'MEMBER' }), current: 'settings' });

    expect(nav.getByText('스터디 설정').getAttribute('aria-current')).toBe('page');
    expect(nav.queryByRole('link', { name: '스터디 설정' })).toBeNull();
  });
});

describe('좁은 화면에서 접는 메뉴', () => {
  const folded = () => screen.getAllByRole('link').filter((link) => link.className === 'study-nav-folded').map((link) => link.textContent);

  it('기수 요약·스터디 정보·스터디 설정은 접어 두고, 메뉴 더 보기를 누르면 펼친다', () => {
    menu({ study: studyDetail(1, '알고리즘 아침반'), current: 'today' });

    const more = screen.getByRole('button', { name: '메뉴 더 보기' });
    expect(more.getAttribute('aria-expanded')).toBe('false');
    expect(folded()).toEqual(['기수 요약', '스터디 정보', '스터디 설정']);
    fireEvent.click(more);
    expect(screen.getByRole('button', { name: '메뉴 접기' }).getAttribute('aria-expanded')).toBe('true');
    expect(folded()).toEqual([]);
    expect(document.activeElement?.textContent).toBe('기수 요약');
  });

  it('접는 화면을 보고 있으면 그 이름은 남기고 이의함을 대신 접는다', () => {
    menu({ study: studyDetail(1, '알고리즘 아침반'), current: 'detail' });

    expect(folded()).toEqual(['기수 요약', '이의함', '스터디 설정']);
  });
});
