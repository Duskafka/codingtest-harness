import { HTTP_LINK } from '../httpLink';

/**
 * 멤버가 적은 바깥 링크. 서버가 http·https만 받지만(9.7) 화면도 다시 확인해, 아니면 링크로 만들지 않는다.
 * 새 창에서 열고 이 사이트의 주소를 넘기지 않는다.
 */
export function ExternalLink({ href, children }: { href: string; children: string }) {
  if (!HTTP_LINK.test(href)) {
    return null;
  }
  return (
    <a href={href} target="_blank" rel="noopener noreferrer">
      {children}
    </a>
  );
}
