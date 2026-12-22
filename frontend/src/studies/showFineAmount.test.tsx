import { fireEvent, screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { defaultRule, me, studyDetail, studyDayStatus } from '../test/fixtures';
import { installFakeApi, json } from '../test/fakeApi';
import { renderRoute } from '../test/render';
import { ruleChanges, ruleLines } from './ruleText';

const LABEL = '공유 카드 벌금 금액 표시';

describe('규칙 항목 "공유 카드 벌금 금액 표시" (S21 만들 것 5, 5.9)', () => {
  it('S21: 만들 때 켜면 규칙에 넣어 보낸다. 기본은 꺼져 있다', async () => {
    const fake = installFakeApi({ 'GET /api/me': me, 'POST /api/studies': () => json(studyDetail(11, '아침반'), 201) });
    renderRoute('/studies/new');

    fireEvent.change(await screen.findByLabelText('스터디 이름'), { target: { value: '아침반' } });
    fireEvent.click(screen.getByText('규칙 바꾸기'));
    const box = screen.getByLabelText<HTMLInputElement>(LABEL);
    expect(box.checked).toBe(false);
    fireEvent.click(box);
    fireEvent.click(screen.getByRole('button', { name: '스터디 만들기' }));

    await screen.findByRole('heading', { name: '스터디를 만들었어요' });
    const post = fake.requests.find((request) => request.method === 'POST');
    expect(await post?.json()).toMatchObject({ rule: { showFineAmount: true } });
  });

  it('S21: 설정에서 켜면 다음 스터디 일부터라고 보여 주고 규칙 전체와 함께 보낸다 (R2)', async () => {
    const study = studyDetail(1, '알고리즘 아침반', {
      season: { seq: 1, startDay: '2026-12-07', endDay: '2027-01-03', status: 'ACTIVE' },
    });
    const fake = installFakeApi({
      'GET /api/me': me,
      'GET /api/studies/1': study,
      'GET /api/studies/1/today': studyDayStatus(),
      'PUT /api/studies/1/rules': study,
    });
    renderRoute('/studies/1/settings');

    fireEvent.click(await screen.findByLabelText(LABEL));

    expect(await screen.findByText('공유 카드 벌금 금액 표시 안 함 → 표시함')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: '규칙 저장' }));
    await waitFor(() => {
      expect(fake.requests.some((request) => request.method === 'PUT')).toBe(true);
    });
    expect(await fake.requests.find((request) => request.method === 'PUT')?.json()).toMatchObject({ showFineAmount: true });
  });

  it('S21: 규칙 요약에 보인다. 벌금 방식이 없고 꺼져 있으면 할 말이 없어 뺀다', () => {
    const on = '카톡·디스코드 카드에 금액 표시';
    const off = '카톡·디스코드 카드에 금액은 표시 안 함';
    expect(ruleLines(defaultRule).some((line) => line.includes('카드에 금액'))).toBe(false);
    expect(ruleLines({ ...defaultRule, penaltyType: 'FINE' })).toContain(off);
    expect(ruleLines({ ...defaultRule, penaltyType: 'FINE', showFineAmount: true })).toContain(on);
    expect(ruleLines({ ...defaultRule, showFineAmount: true })).toContain(on);
  });

  it('S21: 바뀐 항목은 다음 스터디 일부터다 (R2)', () => {
    const before = { ...defaultRule, reminderOffsetMinutes: 120 };
    expect(ruleChanges(before, { ...before, showFineAmount: true })).toEqual([
      { from: 'NEXT_DAY', text: '공유 카드 벌금 금액 표시 안 함 → 표시함' },
    ]);
  });
});
