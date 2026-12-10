import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Zap, Eye, EyeOff, Loader2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { authApi, apiMessage } from '@/services/api'
import { useAuthStore } from '@/store/authStore'
import { toApiEmail } from '@/types'
import { FindIdForm, ResetPasswordForm } from '@/components/auth/AccountRecovery'

const LOGIN_ERROR = '아이디 또는 비밀번호가 올바르지 않습니다.'

const signupError = (err: unknown) => {
  const status = (err as { response?: { status?: number } })?.response?.status
  if (status === 409) return '이미 사용 중인 아이디입니다.'
  if (status === 400) return '입력값을 확인해 주세요. 비밀번호는 8자 이상이어야 합니다.'
  return '회원가입에 실패했습니다. 잠시 후 다시 시도해 주세요.'
}

export function LoginPage() {
  const [mode, setMode] = useState<'login' | 'signup' | 'findId' | 'reset'>('login')
  const [recoveryEmail, setRecoveryEmail] = useState('')
  const [companyName, setCompanyName] = useState('')
  const [loginId, setLoginId] = useState('')
  const [password, setPassword] = useState('')
  const [showPw, setShowPw] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [loading, setLoading] = useState(false)
  const isSignup = mode === 'signup'
  const { login } = useAuthStore()
  const navigate = useNavigate()

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!loginId || !password) { setError('아이디와 비밀번호를 모두 입력해 주세요.'); return }
    if (isSignup) {
      if (!companyName.trim()) { setError('업체명을 입력해 주세요.'); return }
      if (!/^[a-zA-Z0-9._-]{3,30}$/.test(loginId)) {
        setError('아이디는 영문, 숫자, . _ - 만 써서 3~30자로 입력해 주세요.')
        return
      }
      if (password.length < 8) { setError('비밀번호는 8자 이상이어야 합니다.'); return }
      if (recoveryEmail.trim() && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(recoveryEmail.trim())) {
        setError('이메일 주소를 정확히 입력해 주세요.')
        return
      }
    }
    setError('')
    setNotice('')
    setLoading(true)
    try {
      const auth = isSignup
        ? await authApi.register(toApiEmail(loginId), password, companyName.trim(), recoveryEmail.trim())
        : await authApi.login(toApiEmail(loginId), password)
      if (auth.status === 'PENDING' || !auth.token) {
        // 운영 서버는 관리자 승인 후에 쓸 수 있다. 로그인 화면으로 돌려보내고 안내한다.
        setMode('login')
        setPassword('')
        setNotice('가입 신청이 접수되었습니다. 관리자가 승인하면 같은 아이디로 로그인할 수 있습니다.')
        return
      }
      login(auth)
      // 가입 직후에는 네이버 광고 계정부터 연결한다. 연결해야 목표 상담과 분석을 할 수 있다.
      navigate(isSignup ? '/analytics/accounts' : '/dashboard')
    } catch (err) {
      const status = (err as { response?: { status?: number } })?.response?.status
      if (!isSignup && status === 403) {
        // 승인 대기·이용 중지: 서버가 알려 주는 이유를 그대로 보여 준다
        setError(apiMessage(err, '아직 이용할 수 없는 계정입니다. 관리자에게 문의하세요.'))
      } else {
        setError(isSignup ? signupError(err) : LOGIN_ERROR)
      }
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="min-h-screen flex">
      {/* 좌측 패널 */}
      <div className="hidden lg:flex w-1/2 bg-slate-900 flex-col justify-between p-12">
        <div className="flex items-center gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-indigo-500">
            <Zap className="h-5 w-5 text-white" />
          </div>
          <span className="text-lg font-bold text-white">AI 마케팅 에이전트</span>
        </div>

        <div className="space-y-6">
          <h2 className="text-4xl font-bold text-white leading-tight">
            AI로 마케팅 콘텐츠를<br />
            <span className="text-indigo-400">10배 빠르게</span> 만드세요
          </h2>
          <p className="text-slate-400 text-base leading-relaxed max-w-sm">
            블로그, SNS 게시물, 이메일 캠페인, 랜딩 페이지 — 브랜드 톤에 맞춰 AI가 자동으로 생성합니다.
          </p>
          <div className="flex gap-8 pt-2">
            {[['10,000+', '생성된 콘텐츠'], ['500+', '활성 사용자'], ['98%', '만족도']].map(([v, l]) => (
              <div key={l}>
                <p className="text-2xl font-bold text-white">{v}</p>
                <p className="text-xs text-slate-500 mt-0.5">{l}</p>
              </div>
            ))}
          </div>
        </div>

        <p className="text-xs text-slate-600">© 2026 AI 마케팅 에이전트. All rights reserved.</p>
      </div>

      {/* 우측 패널 */}
      <div className="flex flex-1 items-center justify-center bg-background p-8">
        <div className="w-full max-w-sm space-y-8">
          <div className="space-y-2">
            <div className="flex items-center gap-2 lg:hidden mb-6">
              <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-indigo-500">
                <Zap className="h-4 w-4 text-white" />
              </div>
              <span className="font-bold">AI 마케팅 에이전트</span>
            </div>
            <h1 className="text-2xl font-bold">{mode === 'findId' ? '아이디 찾기' : mode === 'reset' ? '비밀번호 찾기' : isSignup ? '업체 회원가입' : '로그인'}</h1>
            <p className="text-sm text-muted-foreground">
              {mode === 'findId'
                ? '가입할 때 등록한 복구 이메일로 아이디를 보내 드립니다.'
                : mode === 'reset'
                  ? '아이디와 복구 이메일이 맞으면 인증번호를 보내 드립니다.'
                  : isSignup
                    ? '가입하면 업체 전용 공간이 만들어지고, 가입한 계정이 그 업체의 관리자가 됩니다.'
                    : '가입한 계정 또는 업체 관리자에게 발급받은 계정으로 로그인하세요.'}
            </p>
          </div>

          {mode === 'findId' && <FindIdForm onBack={() => setMode('login')} />}
          {mode === 'reset' && (
            <ResetPasswordForm
              onBack={() => setMode('login')}
              onDone={(msg, id) => { setMode('login'); setLoginId(id); setPassword(''); setError(''); setNotice(msg) }}
            />
          )}

          {(mode === 'login' || mode === 'signup') && (<>
          <form onSubmit={handleSubmit} className="space-y-4">
            {isSignup && (
              <div className="space-y-1.5">
                <Label htmlFor="companyName">업체명</Label>
                <Input
                  id="companyName"
                  placeholder="예: 제이디엔드"
                  value={companyName}
                  onChange={(e) => setCompanyName(e.target.value)}
                  maxLength={100}
                />
              </div>
            )}

            <div className="space-y-1.5">
              <Label htmlFor="loginId">아이디</Label>
              <Input
                id="loginId"
                placeholder="아이디를 입력하세요"
                value={loginId}
                onChange={(e) => setLoginId(e.target.value)}
                autoComplete="username"
                autoFocus
              />
            </div>

            <div className="space-y-1.5">
              <Label htmlFor="password">비밀번호</Label>
              <div className="relative">
                <Input
                  id="password"
                  type={showPw ? 'text' : 'password'}
                  placeholder={isSignup ? '8자 이상' : '비밀번호를 입력하세요'}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  autoComplete={isSignup ? 'new-password' : 'current-password'}
                  className="pr-10"
                />
                <button
                  type="button"
                  onClick={() => setShowPw(!showPw)}
                  className="absolute right-3 top-1/2 -translate-y-1/2 text-muted-foreground hover:text-foreground"
                >
                  {showPw ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                </button>
              </div>
            </div>

            {isSignup && (
              <div className="space-y-1.5">
                <Label htmlFor="recoveryEmail">복구 이메일 <span className="text-muted-foreground font-normal">(선택)</span></Label>
                <Input
                  id="recoveryEmail"
                  type="email"
                  placeholder="아이디·비밀번호를 잊었을 때 안내받을 이메일"
                  value={recoveryEmail}
                  onChange={(e) => setRecoveryEmail(e.target.value)}
                  autoComplete="email"
                />
              </div>
            )}

            {!isSignup && (
              <div className="flex justify-end gap-3 text-xs">
                <button type="button" className="text-muted-foreground hover:text-foreground hover:underline"
                  onClick={() => { setMode('findId'); setError(''); setNotice('') }}>아이디 찾기</button>
                <span className="text-muted-foreground">|</span>
                <button type="button" className="text-muted-foreground hover:text-foreground hover:underline"
                  onClick={() => { setMode('reset'); setError(''); setNotice('') }}>비밀번호 찾기</button>
              </div>
            )}

            {notice && (
              <p className="rounded-md bg-emerald-50 px-3 py-2 text-sm text-emerald-700">{notice}</p>
            )}
            {error && (
              <p className="text-sm text-destructive">{error}</p>
            )}

            <Button type="submit" className="w-full" disabled={loading}>
              {loading && <Loader2 className="h-4 w-4 animate-spin" />}
              {isSignup ? '가입하고 시작하기' : '로그인'}
            </Button>
          </form>

          <p className="text-center text-xs text-muted-foreground">
            {isSignup ? '이미 계정이 있으신가요? ' : '처음 이용하는 업체인가요? '}
            <button
              type="button"
              className="font-medium text-indigo-600 hover:underline"
              onClick={() => { setMode(isSignup ? 'login' : 'signup'); setError(''); setNotice('') }}
            >
              {isSignup ? '로그인' : '업체 회원가입'}
            </button>
          </p>
          </>)}
        </div>
      </div>
    </div>
  )
}
