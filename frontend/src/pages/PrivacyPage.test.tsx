import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { installFakeApi, loggedOut } from '../test/fakeApi';
import { renderRoute } from '../test/render';

describe('개인정보처리방침 (/privacy, H-08)', () => {
  async function open() {
    installFakeApi({ 'GET /api/me': loggedOut });
    renderRoute('/privacy');
    await screen.findByRole('heading', { level: 1, name: '개인정보처리방침' });
  }

  it('H-08: 로그인하지 않아도 본문 1장부터 11장까지 보인다 (security.md 9.8 처리방침에 넣을 것)', async () => {
    await open();

    expect(screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)).toEqual([
      '1. 처리하는 개인정보와 목적, 보유 기간',
      '2. 다른 사람에게 보이는 정보와 제3자 제공',
      '3. 처리를 맡기는 곳',
      '4. 국외 이전',
      '5. 파기',
      '6. 이용자의 권리와 행사 방법',
      '7. 안전하게 지키는 방법',
      '8. 쿠키와 브라우저 저장소',
      '9. 개인정보 보호책임자와 문의',
      '10. 도움을 받을 수 있는 곳',
      '11. 처리방침의 변경',
    ]);
  });

  it('H-08: 처리를 맡기는 곳과 국외 이전 표에 위탁사가 모두 있다 (security.md 9.8)', async () => {
    await open();

    const processors = screen.getByRole('table', { name: '처리를 맡기는 곳' });
    for (const company of [/Amazon Web Services/, /Supabase/, /Cloudflare/, /GitHub, Inc/, /Discord/, /Google LLC, Apple, Mozilla/]) {
      expect(within(processors).getByRole('cell', { name: company })).toBeTruthy();
    }
    const transfers = screen.getByRole('table', { name: '국외 이전' });
    for (const company of [/^Supabase/, /^Cloudflare, Inc/, /^GitHub, Inc/, /^Discord Inc/, /^Google LLC/, /^Apple/, /^Mozilla/, /^Microsoft/]) {
      expect(within(transfers).getByRole('cell', { name: company })).toBeTruthy();
    }
  });

  it('H-08: 계정 삭제와 알림 설정으로 바로 갈 수 있다', async () => {
    await open();

    expect(screen.getByRole('link', { name: '내 계정' }).getAttribute('href')).toBe('/account');
    expect(screen.getAllByRole('link', { name: '알림 설정' })[0]?.getAttribute('href')).toBe('/notifications');
  });

  it("H-08: 보호책임자는 '운영자'이고 문의 메일을 누르면 메일을 쓸 수 있다 (사람이 정함 2027-01-01)", async () => {
    await open();

    expect(screen.getByText('개인정보 보호책임자:').closest('li')?.textContent).toBe('개인정보 보호책임자: 운영자');
    const mail = within(screen.getByText('문의 메일:').closest('li') as HTMLElement).getByRole('link');
    expect(mail.getAttribute('href')).toMatch(/^mailto:[^@\s]+@[^@\s]+\.[^@\s]+$/);
    expect(mail.getAttribute('href')).toBe(`mailto:${mail.textContent}`);
  });

  it('H-08: 문의 메일로 받은 내용은 답을 마친 날부터 1년 보관한다고 적는다 (사람이 정함 2027-01-01)', async () => {
    await open();

    const inquiries = screen.getByRole('table', { name: '문의' });
    expect(within(inquiries).getByRole('cell', { name: '답을 마친 날부터 1년' })).toBeTruthy();
  });

  it('H-08: 채우지 않은 자리표시가 남아 있지 않다', async () => {
    await open();

    expect(screen.getByRole('main').textContent).not.toMatch(/\[[^\]]*\]/);
  });
});

describe('로그인 버튼 아래 안내', () => {
  it('H-08: 로그인할 때 받는 정보라고 좁혀 말하고 만 14세 이상만 가입할 수 있다고 알린다', async () => {
    installFakeApi({ 'GET /api/me': loggedOut });

    renderRoute('/');

    const consent = await screen.findByText(/^로그인할 때 받는 정보: GitHub ID·이름·프로필 사진뿐이에요\./);
    expect(consent.textContent).toContain('만 14세 이상만 가입할 수 있어요.');
  });
});
