import { useInfiniteQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { api, unwrap } from '../api/client';
import type { Me } from '../auth/useMe';
import { ErrorNotice, Loading } from '../components/Notice';
import { StudyCard } from '../studies/StudyCard';

/** 목록 한 페이지의 크기. 목록 API는 페이지네이션한다 (api.md 4.4, 서버 최대 50). */
export const STUDY_PAGE_SIZE = 20;

export const myStudiesQueryKey = ['studies', 'mine'] as const;

/** 내 스터디 (화면 2, product.md 2.6): 목록, 만들기, 오늘 내 상태. */
export function MyStudiesPage({ me }: { me: Me }) {
  const studies = useInfiniteQuery({
    queryKey: myStudiesQueryKey,
    queryFn: async ({ pageParam }) =>
      unwrap(await api.GET('/api/studies', { params: { query: { page: pageParam, size: STUDY_PAGE_SIZE } } })),
    initialPageParam: 0,
    getNextPageParam: (last) => (last.page.number + 1 < last.page.totalPages ? last.page.number + 1 : undefined),
  });

  return (
    <section className="page">
      <div className="page-head">
        <h1>내 스터디</h1>
        <Link to="/studies/new" className="button button-primary">
          스터디 만들기
        </Link>
      </div>
      {studies.isPending ? (
        <Loading />
      ) : studies.isLoadingError ? (
        <ErrorNotice error={studies.error} fallback="스터디 목록을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요." />
      ) : (
        <StudyList
          studies={studies.data.pages.flatMap((page) => page.content)}
          userId={me.id}
          hasMore={studies.hasNextPage}
          loadingMore={studies.isFetchingNextPage}
          loadMoreFailed={studies.isFetchNextPageError}
          onLoadMore={() => {
            void studies.fetchNextPage();
          }}
        />
      )}
    </section>
  );
}

function StudyList({
  studies,
  userId,
  hasMore,
  loadingMore,
  loadMoreFailed,
  onLoadMore,
}: {
  studies: Parameters<typeof StudyCard>[0]['study'][];
  userId: number;
  hasMore: boolean;
  loadingMore: boolean;
  loadMoreFailed: boolean;
  onLoadMore: () => void;
}) {
  if (studies.length === 0) {
    return (
      <div className="empty">
        <p>아직 가입한 스터디가 없어요.</p>
        <p className="muted">스터디를 만들거나, 받은 초대 링크를 열어 가입하세요.</p>
      </div>
    );
  }
  return (
    <>
      <ul className="study-list">
        {studies.map((study) => (
          <li key={study.id}>
            <StudyCard study={study} userId={userId} />
          </li>
        ))}
      </ul>
      {hasMore ? (
        <div className="more">
          <button type="button" className="button button-quiet" onClick={onLoadMore} disabled={loadingMore}>
            더 보기
          </button>
          {loadMoreFailed && !loadingMore ? (
            <span className="notice-inline" role="alert">
              더 불러오지 못했어요. 더 보기를 다시 눌러 주세요.
            </span>
          ) : null}
        </div>
      ) : null}
    </>
  );
}
