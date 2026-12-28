import { useCallback, useEffect, useState } from 'react'
import { AlertCircle, CheckCircle2, Plus, Power, RefreshCw } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { adControlApi } from '@/services/api'
import type { AdControlOverview, NewAdgroupRequest } from '@/types'
import { AdScopeBar } from '@/components/ads/AdScopeBar'
import { useAdScopeStore } from '@/store/adScopeStore'

/**
 * 광고 켜고 끄기: 네이버의 지금 상태를 읽어 캠페인과 광고그룹을 켜고 끄고, 하루 한도를 바꾸고, 새 광고그룹을 만든다.
 * 광고비가 나갈 수 있는 "켜기"는 한 번 더 눌러야 반영된다. 새 광고그룹은 꺼진 채로 만들어진다.
 */

const won = (v: number) => `${v.toLocaleString()}원`

const STATUS: Record<string, string> = {
  ELIGIBLE: '노출 가능',
  PAUSED: '꺼짐',
  DELETED: '삭제됨',
}

function message(e: unknown, fallback: string) {
  const err = e as { response?: { data?: { message?: string } } }
  return err.response?.data?.message ?? fallback
}

function PowerButton({ label, paused, busy, onChange }: {
  label: string
  paused: boolean
  busy: boolean
  onChange: (paused: boolean) => void
}) {
  const [asking, setAsking] = useState(false)
  useEffect(() => setAsking(false), [paused])

  if (!paused) {
    return (
      <Button size="sm" variant="outline" disabled={busy} onClick={() => onChange(true)} aria-label={`${label} 끄기`}>
        <Power className="mr-1 h-3.5 w-3.5" /> 끄기
      </Button>
    )
  }
  return asking ? (
    <span className="flex gap-1">
      <Button size="sm" disabled={busy} onClick={() => onChange(false)} aria-label={`${label} 정말 켜기`}>
        정말 켜기
      </Button>
      <Button size="sm" variant="ghost" onClick={() => setAsking(false)}>취소</Button>
    </span>
  ) : (
    <Button size="sm" disabled={busy} onClick={() => setAsking(true)} aria-label={`${label} 켜기`}>
      <Power className="mr-1 h-3.5 w-3.5" /> 켜기
    </Button>
  )
}

function StateBadge({ paused, status }: { paused: boolean; status: string | null }) {
  return paused ? (
    <Badge variant="outline" className="text-amber-600">꺼짐</Badge>
  ) : (
    <Badge variant="outline" className="text-emerald-600">켜짐 ({STATUS[status ?? ''] ?? status ?? '상태 모름'})</Badge>
  )
}

const lines = (text: string) => text.split('\n').map((l) => l.trim()).filter(Boolean)

/** "키워드, 입찰가" 와 "제목 | 설명" 줄을 읽는다. 읽지 못한 줄이 있으면 그 줄을 알려 준다. */
function parseForm(form: typeof EMPTY, campaignId: string): NewAdgroupRequest | string {
  const keywords = []
  for (const line of lines(form.keywords)) {
    const m = line.match(/^(.+?)\s*,\s*([\d,]+)원?$/)
    if (!m) return `키워드 줄을 읽지 못했습니다: ${line}`
    keywords.push({ keyword: m[1], bid: Number(m[2].replace(/,/g, '')) })
  }
  const ads = []
  for (const line of lines(form.ads)) {
    const [headline, description, ...rest] = line.split('|').map((s) => s.trim())
    if (!headline || !description || rest.length) return `소재 줄을 읽지 못했습니다: ${line}`
    ads.push({ headline, description })
  }
  const groupBid = Number(form.groupBid.replace(/,/g, ''))
  if (!groupBid) return '그룹 기본 입찰가를 넣어 주세요.'
  return {
    campaignId, name: form.name.trim(), siteUrl: form.siteUrl.trim(), landingUrl: form.landingUrl.trim(), groupBid,
    keywords, ads, restricted: form.restricted.split(/[\n,]/).map((s) => s.trim()).filter(Boolean),
  }
}

const EMPTY = { name: '', siteUrl: '', landingUrl: '', groupBid: '', keywords: '', ads: '', restricted: '' }

export function AdControlPage() {
  const { accountId } = useAdScopeStore()
  const [data, setData] = useState<AdControlOverview | null>(null)
  const [budgets, setBudgets] = useState<Record<string, string>>({})
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [done, setDone] = useState<string | null>(null)
  const [formFor, setFormFor] = useState<string | null>(null)
  const [form, setForm] = useState(EMPTY)

  const load = useCallback(async () => {
    if (!accountId) return
    setBusy(true)
    try {
      setData(await adControlApi.overview())
      setBudgets({})
    } catch (e) {
      setData(null)
      setError(message(e, '네이버의 지금 상태를 읽지 못했습니다.'))
    } finally {
      setBusy(false)
    }
  }, [accountId])

  useEffect(() => {
    setError(null)
    setDone(null)
    void load()
  }, [load])

  /** 바꾼 뒤에는 화면 값을 고치지 않고 네이버에서 다시 읽는다. */
  const change = async (work: () => Promise<unknown>, text: string) => {
    setBusy(true)
    setError(null)
    setDone(null)
    try {
      await work()
      setDone(text)
    } catch (e) {
      setError(message(e, '네이버에 반영하지 못했습니다.'))
    }
    await load()
  }

  const submit = async (campaignId: string) => {
    const request = parseForm(form, campaignId)
    if (typeof request === 'string') {
      setError(request)
      return
    }
    setBusy(true)
    setError(null)
    setDone(null)
    try {
      const r = await adControlApi.createAdgroup(request)
      setDone(`'${request.name}' 그룹을 꺼진 상태로 만들었습니다. 키워드 ${r.keywordsAdded}개, 소재 ${r.adsAdded}개, 제외 키워드 ${r.restrictedAdded}개`)
      if (r.failures.length) setError(`들어가지 않은 항목: ${r.failures.join(', ')}`)
      setForm(EMPTY)
      setFormFor(null)
    } catch (e) {
      setError(message(e, '광고그룹을 만들지 못했습니다.'))
    }
    await load()
  }

  const field = (key: keyof typeof EMPTY, label: string, placeholder: string, area = false) => (
    <div className="space-y-1.5">
      <Label htmlFor={`new-${key}`}>{label}</Label>
      {area ? (
        <Textarea id={`new-${key}`} rows={6} placeholder={placeholder} value={form[key]}
          onChange={(e) => setForm({ ...form, [key]: e.target.value })} />
      ) : (
        <Input id={`new-${key}`} placeholder={placeholder} value={form[key]}
          onChange={(e) => setForm({ ...form, [key]: e.target.value })} />
      )}
    </div>
  )

  return (
    <div className="space-y-6">
      <AdScopeBar showCampaign={false} />

      <Card>
        <CardHeader className="flex-row items-start justify-between space-y-0">
          <div>
            <CardTitle className="text-base">
              남은 광고비 {data ? (data.bizmoney >= 0 ? won(data.bizmoney) : '확인 안 됨') : '-'}
            </CardTitle>
            <CardDescription>네이버의 지금 상태입니다. 충전은 네이버 광고 화면에서 합니다.</CardDescription>
          </div>
          <Button size="sm" variant="outline" onClick={() => void load()} disabled={busy}>
            <RefreshCw className="mr-1 h-3.5 w-3.5" /> 다시 읽기
          </Button>
        </CardHeader>
        <CardContent className="space-y-2 empty:hidden">
          {data?.recordOnly && (
            <p className="text-sm text-amber-700">서버가 기록만 하는 상태라 여기서 바꿔도 네이버에 반영되지 않습니다.</p>
          )}
          {done && <p role="status" className="flex items-center gap-2 text-sm text-emerald-700"><CheckCircle2 className="h-4 w-4 shrink-0" />{done}</p>}
          {error && <p role="alert" className="flex items-center gap-2 text-sm text-red-600"><AlertCircle className="h-4 w-4 shrink-0" />{error}</p>}
        </CardContent>
      </Card>

      {data?.campaigns.map((c) => (
        <Card key={c.id}>
          <CardHeader className="space-y-3">
            <div className="flex flex-wrap items-center gap-3">
              <CardTitle className="text-base">{c.name}</CardTitle>
              <StateBadge paused={c.paused} status={c.status} />
              <PowerButton label={`${c.name} 캠페인`} paused={c.paused} busy={busy}
                onChange={(paused) => void change(() => adControlApi.campaignPaused(c.id, paused),
                  `${c.name} 캠페인을 ${paused ? '껐습니다' : '켰습니다'}.`)} />
            </div>
            <div className="flex flex-wrap items-end gap-2">
              <div className="space-y-1.5">
                <Label htmlFor={`budget-${c.id}`}>하루 한도 (지금 {c.dailyBudget > 0 ? won(c.dailyBudget) : '없음'})</Label>
                <Input id={`budget-${c.id}`} inputMode="numeric" className="w-40" placeholder="15000"
                  value={budgets[c.id] ?? ''} onChange={(e) => setBudgets({ ...budgets, [c.id]: e.target.value })} />
              </div>
              <Button variant="outline" disabled={busy || !budgets[c.id]}
                onClick={() => {
                  const amount = Number(budgets[c.id].replace(/,/g, ''))
                  void change(() => adControlApi.dailyBudget(c.id, amount), `${c.name} 하루 한도를 ${won(amount)}으로 바꿨습니다.`)
                }}>
                한도 바꾸기
              </Button>
            </div>
          </CardHeader>
          <CardContent className="space-y-3">
            <ul className="divide-y rounded-md border">
              {c.adgroups.map((g) => (
                <li key={g.id} className="flex flex-wrap items-center gap-3 px-3 py-2 text-sm">
                  <span className="min-w-0 flex-1 break-words font-medium">{g.name}</span>
                  <span className="text-muted-foreground">키워드 {g.keywords}개, 기본 {won(g.bidAmt)}</span>
                  <StateBadge paused={g.paused} status={g.status} />
                  <PowerButton label={`${g.name} 그룹`} paused={g.paused} busy={busy}
                    onChange={(paused) => void change(() => adControlApi.adgroupPaused(c.id, g.id, paused),
                      `${g.name} 그룹을 ${paused ? '껐습니다' : '켰습니다'}.`)} />
                </li>
              ))}
              {c.adgroups.length === 0 && <li className="px-3 py-2 text-sm text-muted-foreground">광고그룹이 없습니다.</li>}
            </ul>

            {formFor === c.id ? (
              <form className="space-y-3 rounded-md border p-4" onSubmit={(e) => { e.preventDefault(); void submit(c.id) }}>
                <p className="text-sm text-muted-foreground">꺼진 상태로 만들어집니다. 네이버 검수가 끝난 뒤 위에서 켜세요.</p>
                <div className="grid gap-3 md:grid-cols-2">
                  {field('name', '광고그룹 이름', '리스 시험')}
                  {field('groupBid', '그룹 기본 입찰가', '3900')}
                  {field('siteUrl', '사이트', 'https://mytruck.kr')}
                  {field('landingUrl', '누르면 열릴 주소', 'https://mytruck.kr/')}
                  {field('keywords', '키워드와 입찰가 (한 줄에 하나)', '트럭리스, 5000', true)}
                  {field('ads', '소재 (제목 | 설명, 5줄까지)', '트럭 리스 비교 | 여러 금융사 조건을 비교해 드립니다', true)}
                </div>
                {field('restricted', '제외 키워드 (쉼표로 구분)', '중고, 매매')}
                <div className="flex gap-2">
                  <Button type="submit" disabled={busy}>꺼진 상태로 만들기</Button>
                  <Button type="button" variant="ghost" onClick={() => setFormFor(null)}>닫기</Button>
                </div>
              </form>
            ) : (
              <Button size="sm" variant="outline" disabled={busy} onClick={() => { setForm(EMPTY); setFormFor(c.id) }}>
                <Plus className="mr-1 h-3.5 w-3.5" /> 새 광고그룹
              </Button>
            )}
          </CardContent>
        </Card>
      ))}
    </div>
  )
}
