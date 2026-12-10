import { useEffect, useState } from 'react'
import { Loader2, Mail } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { meApi, apiMessage } from '@/services/api'

/** 아이디·비밀번호 찾기에 쓰는 복구 이메일. 바꿀 때 현재 비밀번호로 본인을 확인한다. */
export function RecoveryEmailCard() {
  const [current, setCurrent] = useState<string | null>(null)
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [msg, setMsg] = useState('')
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    meApi.recoveryEmail().then((r) => { setCurrent(r.recoveryEmail); setEmail(r.recoveryEmail ?? '') }).catch(() => {})
  }, [])

  const save = async (e: React.FormEvent) => {
    e.preventDefault()
    if (email.trim() && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) { setError('이메일 주소를 정확히 입력해 주세요.'); return }
    if (!password) { setError('현재 비밀번호를 입력해 주세요.'); return }
    setError(''); setMsg(''); setLoading(true)
    try {
      const r = await meApi.updateRecoveryEmail(password, email.trim())
      setCurrent(r.recoveryEmail)
      setPassword('')
      setMsg(r.recoveryEmail ? '복구 이메일을 저장했습니다.' : '복구 이메일을 지웠습니다.')
    } catch (err) {
      setError(apiMessage(err, '저장하지 못했습니다.'))
    } finally {
      setLoading(false)
    }
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2"><Mail className="h-4 w-4" /> 복구 이메일</CardTitle>
        <CardDescription>
          아이디·비밀번호를 잊었을 때 이 이메일로 안내합니다.
          {current ? ` 현재: ${current}` : ' 아직 등록하지 않았습니다. 등록해 두지 않으면 찾기 기능을 쓸 수 없습니다.'}
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={save} className="space-y-3">
          <div className="space-y-1.5">
            <Label htmlFor="recEmail">이메일</Label>
            <Input id="recEmail" type="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="name@example.com" />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="recPw">현재 비밀번호</Label>
            <Input id="recPw" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" />
          </div>
          {msg && <p className="text-sm text-emerald-700">{msg}</p>}
          {error && <p className="text-sm text-destructive">{error}</p>}
          <Button type="submit" size="sm" disabled={loading}>
            {loading && <Loader2 className="h-4 w-4 animate-spin" />}저장
          </Button>
        </form>
      </CardContent>
    </Card>
  )
}
