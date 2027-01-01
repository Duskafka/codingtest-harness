import '@fontsource/gowun-dodum/400.css';
import '@fontsource/ibm-plex-sans-kr/700.css';
import { QueryClientProvider } from '@tanstack/react-query';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { pushDevice } from './push/pushDevice';
import { createQueryClient } from './queryClient';
import { routes } from './routes';
import './styles.css';

const router = createBrowserRouter(routes);
const queryClient = createQueryClient();

const root = document.getElementById('root');
if (root === null) {
  throw new Error('#root가 없어요 (index.html)');
}
// 알림을 받는 서비스 워커 (S16 만들 것 3). 등록만 하고 권한은 묻지 않는다(5.8, 버튼을 눌렀을 때만). 캐시는 하지 않는다
void pushDevice.register();

createRoot(root).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
);
