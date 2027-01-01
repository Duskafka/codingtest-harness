import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { ExternalLink } from '../components/ExternalLink';
import { RECEIVED_INFO } from '../components/LoginConsent';

/** 처리방침에 공개하는 문의 메일 (사람이 정함 2027-01-01). */
const CONTACT_EMAIL = 'rlarlgus0206@naver.com';

/**
 * 개인정보처리방침 (H-08, security.md 9.8). 게시 위치는 사람이 정했다 (2026-11-30).
 * 다루는 정보, 보유 기간, 위탁사가 바뀌면 이 본문도 함께 고치고, 공개한 뒤에는 11장의 안내 기간을 지킨다.
 */
export function PrivacyPage() {
  return (
    <section className="page policy">
      <h1>개인정보처리방침</h1>
      <p>
        studybot(이하 &apos;서비스&apos;)은 코딩테스트 스터디의 인증, 알림, 정산을 돕는 서비스예요. 꼭 필요한 정보만 처리하고, 실명, 전화번호, 카드
        정보는 받지 않아요. 가입할 때 이메일도 받지 않아요.
      </p>
      <CollectedInfo />
      <Sharing />
      <Processors />
      <Transfers />
      <Disposal />
      <Rights />
      <Safety />
      <BrowserStorage />
      <Contact />
      <Help />
      <section className="policy-section">
        <h2>11. 처리방침의 변경</h2>
        {/* 공개하는 날이 정해지면 날짜로 바꾼다 (H-08) */}
        <p>
          이 처리방침은 서비스를 공개하는 날부터 적용해요. 내용이 바뀌면 시행하기 7일 전부터 이 화면에 바뀐 내용과 시행일을 알려요. 이용자에게
          불리하거나 중요한 변경이면 30일 전부터 알려요.
        </p>
      </section>
      <p>
        <Link to="/">홈으로</Link>
      </p>
    </section>
  );
}

function CollectedInfo() {
  return (
    <section className="policy-section">
      <h2>1. 처리하는 개인정보와 목적, 보유 기간</h2>

      <h3>계정과 로그인</h3>
      <p>로그인할 때 GitHub에서 받는 정보는 {RECEIVED_INFO}예요.</p>
      <PolicyTable
        name="계정과 로그인"
        columns={INFO_COLUMNS}
        rows={[
          ['GitHub 사용자 ID, 로그인명, 프로필 사진 주소', '로그인, 화면에 이름과 사진 표시', '계정을 삭제할 때까지'],
          [
            '가입한 시각, 계정을 삭제한 시각',
            '계정 관리, 백업을 복원한 뒤 삭제한 계정을 다시 지우기',
            '서비스를 운영하는 동안. 계정을 삭제하면 이름, GitHub ID, 사진 없이 시각만 남아요',
          ],
          ['로그인 세션', '로그인 유지', '마지막으로 쓴 때부터 30일. 로그아웃하거나 계정을 삭제하면 바로 삭제'],
        ]}
      />

      <h3>풀이 인증</h3>
      <PolicyTable
        name="풀이 인증"
        columns={INFO_COLUMNS}
        rows={[
          ['연결한 저장소의 ID, 이름, 기본 브랜치', '커밋을 풀이로 인정', '계정을 삭제할 때까지'],
          ['푼 문제, 인정 시각, 커밋 번호, 파일 경로', '풀이 인증', '계정을 삭제할 때까지'],
          ['수동 인증의 문제, 증거 링크, 메모', '풀이 인증', '계정을 삭제할 때까지'],
          [
            'GitHub App을 설치한 계정의 ID와 로그인명',
            '가입할 때 연결, 설치 상태 관리',
            '설치를 지우고 30일 뒤까지. 계정을 삭제하면 바로 삭제',
          ],
          [
            'GitHub가 보낸 알림의 원본. 커밋 작성자의 이름과 이메일이 들어 있을 수 있어요',
            '커밋 처리, 장애 분석',
            '받은 날부터 14일. 계정을 삭제해도 이 기간까지 남아요',
          ],
        ]}
      />
      <p>
        커밋 작성자의 이름과 이메일은 풀이 기록에 옮기지 않아요. 서비스에 가입하지 않고 GitHub App만 설치한 분의 계정 ID와 로그인명도 위 기간만큼
        보관해요.
      </p>

      <h3>스터디와 정산</h3>
      <PolicyTable
        name="스터디와 정산"
        columns={INFO_COLUMNS}
        rows={[
          ['스터디 가입, 탈퇴 시각과 다음 기수 참여 답변', '판정하고 정산할 사람 확인', '서비스를 운영하는 동안'],
          ['날마다의 성공, 실패, 면제 판정', '스터디 운영', '서비스를 운영하는 동안'],
          [
            '벌금, 보증금, 납부 기록과 방장이 쓴 메모',
            '정산. 서비스가 실제 돈을 받거나 보내지는 않아요',
            '서비스를 운영하는 동안. 내 기록에 달린 메모는 계정을 삭제하면 지워요',
          ],
          [
            '이의 신청의 신청자, 결정한 사람, 사유, 증거 링크',
            '판정을 바로잡고 근거를 남기기',
            '서비스를 운영하는 동안. 내가 쓴 사유와 증거 링크는 계정을 삭제하면 지워요',
          ],
          [
            '초대를 만든 사람, 규칙을 바꾼 사람, 방장을 넘기고 받은 사람과 그 시각',
            '스터디 운영, 바뀐 내용 확인',
            '서비스를 운영하는 동안',
          ],
        ]}
      />
      <p>
        이 표의 기록은 다른 멤버의 정산에도 쓰여서 계정을 삭제해도 남아요. 대신 이름을 &apos;탈퇴한 사용자&apos;로 바꾸고 GitHub ID와 사진을 지워요.
      </p>

      <h3>알림</h3>
      <PolicyTable
        name="알림"
        columns={INFO_COLUMNS}
        rows={[
          [
            '알림을 켠 기기의 푸시 주소와 암호화 키, 브라우저와 기기의 종류, 등록한 시각과 마지막으로 보낸 시각',
            '웹 푸시 알림',
            '기기 등록을 해제하거나, 그 기기에서 로그아웃하거나, 주소가 만료되거나, 계정을 삭제할 때까지',
          ],
          ['두 번째 알림 시각, 방해 금지 시간', '원하는 시간에 알림', '계정을 삭제할 때까지'],
          ['보낸 알림의 종류, 문구, 상태, 시각', '발송, 장애 분석, 통계', '만든 날부터 90일. 계정을 삭제해도 이 기간까지 남아요'],
          [
            '디스코드 사용자 ID (디스코드 명령을 연결한 경우)',
            '디스코드에서 명령을 친 사람 확인',
            '연결을 해제하거나 계정을 삭제할 때까지',
          ],
        ]}
      />
      <p>
        디스코드의 <code>/연결</code> 명령을 너무 자주 치는 것을 막으려고, 친 사람의 디스코드 사용자 ID를 서버 메모리에도 둬요. 이것은 서버
        프로그램을 다시 시작하면 사라져요.
      </p>

      <h3>자동으로 남는 기록</h3>
      <PolicyTable
        name="자동으로 남는 기록"
        columns={INFO_COLUMNS}
        rows={[
          [
            '접속 로그와 웹 서버의 오류 로그: IP 주소, 접속 시각, 요청한 주소, 직전 화면의 주소, 브라우저와 기기의 종류',
            '보안, 장애 분석',
            '30일',
          ],
          [
            '서비스 로그: 사용자, 저장소, 설치의 내부 번호와 오류의 종류, 삭제한 계정의 가입 시각',
            '장애 분석, 백업 복원',
            '30일',
          ],
          ['데이터베이스 서버의 오류 로그. 오류가 난 요청에 있던 값이 들어 있을 수 있어요', '장애 분석', '1일'],
          ['암호화한 데이터베이스 백업. 위에서 데이터베이스에 저장하는 항목이 모두 들어 있어요', '장애 복구', '30일'],
        ]}
      />

      <h3>문의</h3>
      <PolicyTable
        name="문의"
        columns={INFO_COLUMNS}
        rows={[
          [
            '문의 메일(네이버 메일)로 받은 보낸 사람의 이름과 메일 주소, 문의 내용, 본인이나 대리인 확인 자료',
            '문의와 요청에 답하기, 처리한 내용 확인',
            '답을 마친 날부터 1년',
          ],
        ]}
      />

      <h3>처리하는 근거</h3>
      <p>
        계정, 풀이, 스터디, 알림 정보는 이용자가 요청한 서비스를 제공하는 데 필요해서 처리해요(개인정보 보호법 제15조제1항제4호). 로그, 백업,
        GitHub 알림 원본, 문의 메일은 서비스를 안전하게 운영하고 문의에 답할 정당한 이익을 위해 필요한 만큼만 처리해요(같은 항 제6호).
      </p>

      <h3>만 14세 미만</h3>
      <p>만 14세 미만은 가입할 수 없어요. 만 14세 미만의 계정을 알게 되면 삭제해요.</p>
    </section>
  );
}

function Sharing() {
  return (
    <section className="policy-section">
      <h2>2. 다른 사람에게 보이는 정보와 제3자 제공</h2>
      <p>개인정보를 팔거나 광고에 쓰지 않아요. 아래 경우에만 다른 사람에게 보이거나 전달돼요.</p>
      <ul>
        <li>
          <strong>같은 스터디의 멤버:</strong> 로그인명, 프로필 사진, 푼 문제, 판정, 정산 기록, 수동 인증의 증거 링크를 봐요.
        </li>
        <li>
          <strong>이의 신청:</strong> 사유, 증거 링크, 결정 내용은 방장, 신청한 사람, 이의의 대상이 된 멤버가 봐요. 방장 본인에 대한 이의는 스터디의 모든
          멤버가 봐요. 판단에 필요한 수동 인증의 메모와, 신청한 사람이 그날과 다음 날 GitHub로 보낸 풀이도 함께 보여요.
        </li>
        <li>
          <strong>스터디의 디스코드 채널:</strong> 방장이 채널을 연결하면 인증 현황, 결과, 정산을 그 채널에 올려요. 아직 못 푼 멤버, 실패한 멤버, 낼
          돈이 있는 멤버의 로그인명이 들어가고, 방장이 켜면 금액도 들어가요. 그 채널을 볼 수 있는 사람은 모두 봐요.
        </li>
        <li>
          <strong>카카오톡 공유:</strong> 방장이 공유 버튼을 누르면 방장이 고른 채팅방에 현황이나 정산이 전달돼요. 들어가는 내용은 디스코드와
          같아요. 공유 버튼이 있는 화면을 열면 방장의 브라우저가 카카오에 직접 접속해서, 카카오가 IP 주소와 브라우저 정보를 받을 수 있어요.
        </li>
        <li>
          <strong>프로필 사진:</strong> 사진은 브라우저가 GitHub에서 직접 받아요. 그래서 GitHub가 IP 주소와 브라우저 정보를 받을 수 있어요.
        </li>
        <li>
          <strong>법에 따른 요구:</strong> 법률에 특별한 규정이 있거나 수사기관이 법이 정한 절차에 따라 요구하면 제공할 수 있어요.
        </li>
      </ul>
    </section>
  );
}

function Processors() {
  return (
    <section className="policy-section">
      <h2>3. 처리를 맡기는 곳</h2>
      <p>서비스를 운영하려고 아래 회사에 개인정보 처리를 맡겨요.</p>
      <PolicyTable
        name="처리를 맡기는 곳"
        columns={['회사', '맡기는 일']}
        rows={[
          ['Amazon Web Services Korea LLC', '서버 운영과 로그 보관 (서울)'],
          ['Supabase Pte. Ltd.', '데이터베이스 운영 (서울에 저장)'],
          ['Cloudflare, Inc.', '접속 중계와 보안, 암호화한 백업 보관'],
          ['GitHub, Inc.', '로그인 확인, 커밋 알림 전달'],
          ['Discord Inc.', '스터디 채널 게시, 디스코드 명령 처리'],
          ['Google LLC, Apple, Mozilla Corporation, Microsoft Corporation', '웹 푸시 알림 전달. 쓰는 브라우저에 따라 한 곳만 해당돼요'],
        ]}
      />
    </section>
  );
}

const PUSH_ITEMS = '기기의 푸시 주소, 암호화한 알림 내용';
const PUSH_WHEN = '알림을 보낼 때, 암호화한 통신';

function Transfers() {
  return (
    <section className="policy-section">
      <h2>4. 국외 이전</h2>
      <p>
        맡기는 곳 가운데 일부는 외국 회사라 개인정보가 국외로 이전돼요. 서비스를 제공하는 데 필요한 처리위탁과 보관이라, 개인정보 보호법
        제28조의8제1항제3호가목에 따라 여기에 알려요.
      </p>
      <PolicyTable
        name="국외 이전"
        columns={['이전받는 곳과 연락처', '나라', '이전하는 항목', '시기와 방법', '이용 목적과 보유 기간']}
        rows={[
          [
            'Supabase Pte. Ltd. (privacy@supabase.com)',
            '싱가포르, 미국. 로그는 유럽연합',
            '1장에서 데이터베이스에 저장하는 항목. 저장은 서울에 하지만 장애 지원 때 국외에서 볼 수 있어요',
            '지원이 필요하거나 로그가 생길 때, 암호화한 통신',
            '데이터베이스 운영. 1장의 기간까지, 로그는 1일',
          ],
          [
            'Cloudflare, Inc. (dpo@cloudflare.com)',
            '미국 등 Cloudflare가 서버를 둔 나라',
            'IP 주소, 브라우저 정보, 주고받는 내용, 암호화한 백업',
            '접속할 때마다, 백업은 매일. 암호화한 통신',
            '접속 중계와 보안은 Cloudflare가 정한 기간, 백업은 30일',
          ],
          [
            'GitHub, Inc. (privacy@github.com)',
            '미국',
            'GitHub 사용자 ID, 앱 설치 번호, 연결한 저장소',
            '로그인, 저장소 연결, 계정 삭제 때. 암호화한 통신',
            '로그인 확인과 커밋 알림 전달. GitHub가 정한 기간',
          ],
          [
            'Discord Inc. (privacy@discord.com)',
            '미국',
            '채널에 올리는 로그인명, 판정, 정산 내용. 명령에 대한 답',
            '채널에 올리거나 명령에 답할 때, 암호화한 통신',
            '게시와 명령 처리. 채널에서 지우거나 Discord가 정한 기간까지',
          ],
          ['Google LLC (googlekrsupport@google.com)', '미국', PUSH_ITEMS, PUSH_WHEN, 'Chrome 등의 알림 전달. Google이 정한 기간'],
          ['Apple (privacyoffice_korea@apple.com)', '미국', PUSH_ITEMS, PUSH_WHEN, 'Safari의 알림 전달. Apple이 정한 기간'],
          ['Mozilla Corporation (compliance@mozilla.com)', '미국', PUSH_ITEMS, PUSH_WHEN, 'Firefox의 알림 전달. Mozilla가 정한 기간'],
          ['Microsoft Corporation (mskoreaprivacy@microsoft.com)', '미국', PUSH_ITEMS, PUSH_WHEN, 'Edge의 알림 전달. Microsoft가 정한 기간'],
        ]}
      />
      <p>국외 이전을 원하지 않으면 아래처럼 거부할 수 있어요.</p>
      <ul>
        <li>
          <strong>푸시 알림:</strong> <Link to="/notifications">알림 설정</Link>에서 기기 등록을 해제하면 돼요. 웹 푸시 알림만 받지 못해요.
        </li>
        <li>
          <strong>디스코드 명령:</strong> <Link to="/notifications">알림 설정</Link>에서 연결을 해제하면 돼요. 디스코드에서 명령을 쓸 수 없어요.
        </li>
        <li>
          <strong>디스코드 채널 게시:</strong> 방장에게 채널 연결을 꺼 달라고 하거나 스터디에서 탈퇴하면 돼요.
        </li>
        <li>
          <strong>Supabase, Cloudflare, GitHub:</strong> 서비스에 꼭 필요해서, 거부하려면 가입하지 않거나 계정을 삭제해야 해요.
        </li>
      </ul>
    </section>
  );
}

function Disposal() {
  return (
    <section className="policy-section">
      <h2>5. 파기</h2>
      <p>보유 기간이 끝나거나 계정을 삭제하면, 1장에 따로 적은 것을 빼고 지체 없이 지워요.</p>
      <ul>
        <li>
          <strong>데이터베이스:</strong> 계정을 삭제하면 바로 지워요. 기간이 정해진 기록은 자동 작업이 한 시간마다 찾아 지워요.
        </li>
        <li>
          <strong>로그와 백업:</strong> 30일이 지나면 자동으로 지워요. 계정을 삭제하기 전에 만든 백업에는 그 정보가 30일까지 남아요. 그 백업을 복원하게
          되면 서비스를 다시 열기 전에 삭제한 계정을 다시 지워요.
        </li>
        <li>
          <strong>문의 내용:</strong> 답을 마친 날부터 1년이 지나면 운영자가 직접 지워요.
        </li>
        <li>
          <strong>GitHub App:</strong> 계정을 삭제하면 GitHub에 설치한 앱도 지우도록 요청해요. 실패하면 직접 지우는 방법을 알려 드려요.
        </li>
      </ul>
      <p>
        모두 전자 파일이고 종이 서류는 없어요. 다른 멤버가 쓴 글에 적힌 내 이름은 자동으로 찾아 지우지 못해요. 알려 주시면 확인해서 지워 드려요.
      </p>
    </section>
  );
}

function Rights() {
  return (
    <section className="policy-section">
      <h2>6. 이용자의 권리와 행사 방법</h2>
      <p>내 개인정보를 보고, 고치고, 지우고, 처리를 멈춰 달라고 요구하거나 동의를 거둘 수 있어요.</p>
      <ul>
        <li>
          <strong>방법:</strong> 9장의 문의 메일로 요청해 주세요. 본인인지 확인한 뒤, 요청받은 날부터 10일 안에 처리하거나 처리할 수 없는 까닭을 알려
          드려요.
        </li>
        <li>
          <strong>서비스에서 바로 할 수 있는 것:</strong> 내 풀이 보기, 저장소 연결 바꾸기, 알림 받는 기기 해제, 디스코드 연결 해제,{' '}
          <Link to="/account">내 계정</Link>에서 계정 삭제.
        </li>
        <li>
          <strong>GitHub에서 할 수 있는 것:</strong> 로그인명과 프로필 사진은 GitHub에서 바꾼 뒤 다시 로그인하면 바뀌어요. GitHub 설정에서 앱을 지우면
          커밋 알림이 더 오지 않아요.
        </li>
        <li>
          <strong>대리인:</strong> 법정대리인이나 위임받은 사람도 요청할 수 있어요. 이때는 위임장 같은 확인 자료가 필요해요.
        </li>
      </ul>
      <p>
        다른 멤버의 정산에 필요한 기록은 지우는 대신 1장처럼 이름을 바꿔 남길 수 있어요. 법이 요구를 제한하는 경우에도 까닭을 알려 드려요.
      </p>
    </section>
  );
}

function Safety() {
  return (
    <section className="policy-section">
      <h2>7. 안전하게 지키는 방법</h2>
      <ul>
        <li>
          <strong>접근 제한:</strong> 스터디의 기록은 그 스터디의 멤버만 볼 수 있게 막아요. 서버와 데이터베이스에는 운영자만 들어가요.
        </li>
        <li>
          <strong>암호화:</strong> 주고받는 내용은 HTTPS로 암호화해요. 백업은 암호화하고, 푸는 키는 서버에 두지 않아요.
        </li>
        <li>
          <strong>계정 보호:</strong> 운영에 쓰는 계정은 2단계 인증을 켜요. GitHub 비밀번호는 받지 않고, 로그인할 때 받은 접근 토큰도 저장하지 않아요.
        </li>
        <li>
          <strong>기록 줄이기:</strong> 접속 로그에 주소의 <code>?</code> 뒤를 남기지 않고, 외부에서 온 원본은 정한 기간이 지나면 지워요.
        </li>
      </ul>
    </section>
  );
}

function BrowserStorage() {
  return (
    <section className="policy-section">
      <h2>8. 쿠키와 브라우저 저장소</h2>
      <p>로그인과 보안에 필요한 것만 써요. 광고나 방문 분석용 쿠키는 쓰지 않아요.</p>
      <PolicyTable
        name="쿠키와 브라우저 저장소"
        columns={['이름', '쓰는 곳', '기간']}
        rows={[
          [
            <>
              <code>__Host-Http-SESSION</code> 쿠키
            </>,
            '로그인 유지',
            '마지막으로 쓴 때부터 30일',
          ],
          [
            <>
              <code>XSRF-TOKEN</code> 쿠키
            </>,
            '다른 사이트가 몰래 보낸 요청 막기',
            '브라우저를 닫을 때까지',
          ],
          ['브라우저 저장소의 알림 기기 정보', '이 기기의 알림 등록 확인', '등록을 해제하거나 로그아웃할 때까지'],
          ['브라우저 저장소의 초대 정보', '로그인한 뒤 초대 화면으로 돌아가기', '로그인하거나 탭을 닫을 때까지'],
        ]}
      />
      <p>브라우저 설정에서 쿠키를 막거나 지울 수 있어요. 막으면 로그인할 수 없어요.</p>
    </section>
  );
}

function Contact() {
  return (
    <section className="policy-section">
      <h2>9. 개인정보 보호책임자와 문의</h2>
      <p>개인정보에 관한 문의, 요청, 불만은 아래로 보내 주세요.</p>
      <ul>
        <li>
          <strong>개인정보 보호책임자:</strong> 운영자
        </li>
        <li>
          <strong>문의 메일:</strong> <a href={`mailto:${CONTACT_EMAIL}`}>{CONTACT_EMAIL}</a>
        </li>
      </ul>
    </section>
  );
}

function Help() {
  return (
    <section className="policy-section">
      <h2>10. 도움을 받을 수 있는 곳</h2>
      <p>개인정보 침해에 대한 상담이나 분쟁 조정이 필요하면 아래 기관에 문의할 수 있어요.</p>
      <PolicyTable
        name="도움을 받을 수 있는 곳"
        columns={['기관', '전화', '홈페이지']}
        rows={[
          ['개인정보분쟁조정위원회', '1833-6972', <ExternalLink href="https://www.kopico.go.kr">kopico.go.kr</ExternalLink>],
          ['개인정보침해신고센터', '118', <ExternalLink href="https://privacy.kisa.or.kr">privacy.kisa.or.kr</ExternalLink>],
          ['대검찰청', '1301', <ExternalLink href="https://www.spo.go.kr">spo.go.kr</ExternalLink>],
          ['경찰청', '182', <ExternalLink href="https://ecrm.cyber.go.kr">ecrm.cyber.go.kr</ExternalLink>],
        ]}
      />
    </section>
  );
}

const INFO_COLUMNS = ['항목', '쓰는 곳', '보유 기간'] as const;

/**
 * 처리방침의 표. 좁은 화면에서는 한 줄을 한 묶음으로 세우고, 첫 칸은 제목처럼, 나머지 칸은 열 이름과 함께 보여 준다(styles.css `.policy-table`).
 * 그때 display가 바뀌어도 표로 읽히도록 role을 직접 적는다. 줄은 바뀌지 않으므로 순서를 key로 쓴다.
 */
function PolicyTable({ name, columns, rows }: { name: string; columns: readonly string[]; rows: readonly (readonly ReactNode[])[] }) {
  return (
    <table className="policy-table" role="table" aria-label={name}>
      <thead role="rowgroup">
        <tr role="row">
          {columns.map((column) => (
            <th key={column} role="columnheader" scope="col">
              {column}
            </th>
          ))}
        </tr>
      </thead>
      <tbody role="rowgroup">
        {rows.map((cells, row) => (
          <tr key={row} role="row">
            {cells.map((cell, index) => (
              <td key={columns[index]} role="cell">
                <span className="policy-label" aria-hidden="true">
                  {columns[index]}
                </span>
                {cell}
              </td>
            ))}
          </tr>
        ))}
      </tbody>
    </table>
  );
}
