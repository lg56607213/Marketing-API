import { useState } from 'react'
import { Loader2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { authApi, apiMessage } from '@/services/api'
import { toApiEmail } from '@/types'

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

/** 아이디 찾기: 등록한 복구 이메일로 아이디를 받는다. */
export function FindIdForm({ onBack }: { onBack: () => void }) {
  const [email, setEmail] = useState('')
  const [msg, setMsg] = useState('')
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!EMAIL_RE.test(email.trim())) { setError('이메일 주소를 정확히 입력해 주세요.'); return }
    setError(''); setMsg(''); setLoading(true)
    try {
      setMsg((await authApi.findId(email.trim())).message)
    } catch (err) {
      setError(apiMessage(err, '요청에 실패했습니다. 잠시 후 다시 시도해 주세요.'))
    } finally {
      setLoading(false)
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4">
      <div className="space-y-1.5">
        <Label htmlFor="findEmail">복구 이메일</Label>
        <Input id="findEmail" type="email" placeholder="가입할 때 등록한 이메일" value={email}
          onChange={(e) => setEmail(e.target.value)} autoFocus />
        <p className="text-xs text-muted-foreground">등록된 이메일이면 그 메일로 아이디를 보내 드립니다.</p>
      </div>
      {msg && <p className="rounded-md bg-emerald-50 px-3 py-2 text-sm text-emerald-700">{msg}</p>}
      {error && <p className="text-sm text-destructive">{error}</p>}
      <Button type="submit" className="w-full" disabled={loading}>
        {loading && <Loader2 className="h-4 w-4 animate-spin" />}아이디 받기
      </Button>
      <BackLink onBack={onBack} />
    </form>
  )
}

/** 비밀번호 찾기: 아이디 + 복구 이메일 → 인증번호 → 새 비밀번호. */
export function ResetPasswordForm({ onBack, onDone }: {
  onBack: () => void
  onDone: (notice: string, loginId: string) => void
}) {
  const [step, setStep] = useState<'request' | 'confirm'>('request')
  const [loginId, setLoginId] = useState('')
  const [email, setEmail] = useState('')
  const [code, setCode] = useState('')
  const [pw, setPw] = useState('')
  const [pw2, setPw2] = useState('')
  const [msg, setMsg] = useState('')
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  const request = async (e?: React.FormEvent) => {
    e?.preventDefault()
    if (!loginId.trim()) { setError('아이디를 입력해 주세요.'); return }
    if (!EMAIL_RE.test(email.trim())) { setError('복구 이메일을 정확히 입력해 주세요.'); return }
    setError(''); setMsg(''); setLoading(true)
    try {
      setMsg((await authApi.requestReset(toApiEmail(loginId.trim()), email.trim())).message)
      setStep('confirm')
    } catch (err) {
      setError(apiMessage(err, '요청에 실패했습니다. 잠시 후 다시 시도해 주세요.'))
    } finally {
      setLoading(false)
    }
  }

  const confirm = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!/^[0-9]{6}$/.test(code.trim())) { setError('메일로 받은 6자리 숫자를 입력해 주세요.'); return }
    if (pw.length < 8) { setError('새 비밀번호는 8자 이상이어야 합니다.'); return }
    if (pw !== pw2) { setError('새 비밀번호가 서로 다릅니다.'); return }
    setError(''); setLoading(true)
    try {
      const res = await authApi.confirmReset(toApiEmail(loginId.trim()), code.trim(), pw)
      onDone(res.message, loginId.trim())
    } catch (err) {
      setError(apiMessage(err, '인증번호가 올바르지 않거나 만료되었습니다.'))
    } finally {
      setLoading(false)
    }
  }

  if (step === 'request') {
    return (
      <form onSubmit={request} className="space-y-4">
        <div className="space-y-1.5">
          <Label htmlFor="resetId">아이디</Label>
          <Input id="resetId" value={loginId} onChange={(e) => setLoginId(e.target.value)} autoComplete="username" autoFocus />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="resetEmail">복구 이메일</Label>
          <Input id="resetEmail" type="email" placeholder="가입할 때 등록한 이메일" value={email}
            onChange={(e) => setEmail(e.target.value)} />
        </div>
        {error && <p className="text-sm text-destructive">{error}</p>}
        <Button type="submit" className="w-full" disabled={loading}>
          {loading && <Loader2 className="h-4 w-4 animate-spin" />}인증번호 받기
        </Button>
        <BackLink onBack={onBack} />
      </form>
    )
  }

  return (
    <form onSubmit={confirm} className="space-y-4">
      {msg && <p className="rounded-md bg-emerald-50 px-3 py-2 text-sm text-emerald-700">{msg}</p>}
      <div className="space-y-1.5">
        <Label htmlFor="resetCode">인증번호 (6자리, 10분 안에 입력)</Label>
        <Input id="resetCode" inputMode="numeric" maxLength={6} value={code}
          onChange={(e) => setCode(e.target.value.replace(/[^0-9]/g, ''))} autoFocus />
      </div>
      <div className="space-y-1.5">
        <Label htmlFor="resetPw">새 비밀번호</Label>
        <Input id="resetPw" type="password" placeholder="8자 이상" value={pw}
          onChange={(e) => setPw(e.target.value)} autoComplete="new-password" />
      </div>
      <div className="space-y-1.5">
        <Label htmlFor="resetPw2">새 비밀번호 확인</Label>
        <Input id="resetPw2" type="password" value={pw2}
          onChange={(e) => setPw2(e.target.value)} autoComplete="new-password" />
      </div>
      {error && <p className="text-sm text-destructive">{error}</p>}
      <Button type="submit" className="w-full" disabled={loading}>
        {loading && <Loader2 className="h-4 w-4 animate-spin" />}비밀번호 바꾸기
      </Button>
      <div className="flex justify-between text-xs">
        <button type="button" className="font-medium text-indigo-600 hover:underline" disabled={loading}
          onClick={() => request()}>인증번호 다시 받기</button>
        <button type="button" className="font-medium text-indigo-600 hover:underline" onClick={onBack}>
          로그인으로 돌아가기
        </button>
      </div>
    </form>
  )
}

function BackLink({ onBack }: { onBack: () => void }) {
  return (
    <p className="text-center">
      <button type="button" className="text-xs font-medium text-indigo-600 hover:underline" onClick={onBack}>
        로그인으로 돌아가기
      </button>
    </p>
  )
}
