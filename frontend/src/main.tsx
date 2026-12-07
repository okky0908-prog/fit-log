import { QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, RouterProvider } from 'react-router'
import { ToastProvider } from './components/Toast'
import { AuthProvider } from './lib/auth/AuthProvider'
import { installGlobalErrorHandlers, reportError } from './lib/errorReporting'
import { createQueryClient } from './lib/queryClient'
import { configureZod } from './lib/validation/zodConfig'
import { routes } from './pages/routes'
import './index.css'

// 入力チェック（Zod）が、本番の CSP で止められる `new Function` を試さないようにする（最初の入力チェックより前に）
configureZod()

const router = createBrowserRouter(routes)

// 捕まえ損ねた例外・Promise の失敗をサーバーに送る（A-130）
installGlobalErrorHandlers(reportError)

// アプリの入口。サーバーのデータ（TanStack Query）・お知らせ・ログインの状態・画面の切り替えの順に包む。
// お知らせは画面の切り替えの外に置き、画面を移ったあとも出し続ける
createRoot(document.getElementById('root')!, {
  // 画面の切り替え（router）の外で起きた表示中のエラー（AuthProvider など）。画面の中のものは ErrorPage が受け止めて送る
  onUncaughtError: (error, info) => {
    reportError('render', error, info.componentStack)
    console.error(error)
  },
}).render(
  <StrictMode>
    <QueryClientProvider client={createQueryClient()}>
      <ToastProvider>
        <AuthProvider>
          <RouterProvider router={router} />
        </AuthProvider>
      </ToastProvider>
    </QueryClientProvider>
  </StrictMode>,
)
