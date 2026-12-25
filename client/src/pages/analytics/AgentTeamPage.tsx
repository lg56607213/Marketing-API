import { useCallback, useEffect, useState } from 'react'
import { AlertCircle, Bot, Loader2, Mail, Play } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { agentTeamApi } from '@/services/api'
import type { AgentCampaignFacts, AgentRunListItem, AgentRunResult, AgentTotals } from '@/types'
import { AdScopeBar } from '@/components/ads/AdScopeBar'
import { useAdScopeStore } from '@/store/adScopeStore'
import { cn } from '@/lib/utils'

/**
 * 마케팅 에이전트 팀: 기획팀·마케팅팀·자금관리팀이 보고하고 총괄기획자가 판단·실행한 기록.
 * 하루 7번 자동으로 돌고, 아침 보고와 실제로 바꾼 것이 있을 때 메일을 보낸다.
 */

const num = (v: number) => (v ?? 0).toLocaleString()
const won = (v: number) => `${Math.round(v ?? 0).toLocaleString()}원`
const time = (s: string) => s.replace('T', ' ').slice(0, 16)

function errorText(e: unknown) {
  const err = e as { response?: { data?: { message?: string } }; message?: string }
  return err.response?.data?.message ?? err.message ?? '불러오지 못했습니다.'
}

const TH = 'px-2 py-1.5 text-left font-semibold whitespace-nowrap bg-muted/60'
const TD = 'px-2 py-1.5 border-t align-top'
const TDR = cn(TD, 'text-right tabular-nums whitespace-nowrap')

export function AgentTeamPage() {
  const { accountId } = useAdScopeStore()
  const [runs, setRuns] = useState<AgentRunListItem[]>([])
  const [selected, setSelected] = useState<AgentRunResult | null>(null)
  const [loading, setLoading] = useState(false)
  const [running, setRunning] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const open = useCallback(async (id: number) => {
    setError(null)
    try {
      setSelected(await agentTeamApi.detail(id))
    } catch (e) {
      setError(errorText(e))
    }
  }, [])

  const load = useCallback(async () => {
    if (!accountId) return
    setLoading(true)
    setError(null)
    try {
      const list = await agentTeamApi.runs()
      setRuns(list)
      if (list.length > 0) await open(list[0].id)
      else setSelected(null)
    } catch (e) {
      setError(errorText(e))
    } finally {
      setLoading(false)
    }
  }, [accountId, open])

  useEffect(() => {
    load()
  }, [load])

  const runNow = async () => {
    if (!window.confirm('지금 에이전트 팀을 돌릴까요? 판단에 따라 일예산·키워드가 실제로 바뀌고 보고 메일이 나갑니다.')) return
    setRunning(true)
    setError(null)
    try {
      const r = await agentTeamApi.runNow(true)
      setSelected(r)
      setRuns(await agentTeamApi.runs())
    } catch (e) {
      setError(errorText(e))
    } finally {
      setRunning(false)
    }
  }

  const director = selected?.reports.find((r) => r.team === '총괄기획자')
  const teams = selected?.reports.filter((r) => r.team !== '총괄기획자') ?? []

  return (
    <div className="space-y-4">
      <AdScopeBar />
      <Card>
        <CardHeader className="flex flex-row items-start justify-between gap-4">
          <div>
            <CardTitle className="flex items-center gap-2">
              <Bot className="h-5 w-5" /> 마케팅 에이전트 팀
            </CardTitle>
            <CardDescription>
              기획팀 · 마케팅팀 · 자금관리팀이 보고하면 총괄기획자가 판단해 일예산 조정, 키워드 중지, 제외 키워드를 실행하고 메일로 보고합니다.
              하루 7번(0·6·9·12·15·18·21시) 자동으로 돌고, 입찰가는 실시간 입찰이 매시간 맞춥니다.
            </CardDescription>
          </div>
          <Button onClick={runNow} disabled={running || !accountId}>
            {running ? <Loader2 className="mr-1 h-4 w-4 animate-spin" /> : <Play className="mr-1 h-4 w-4" />}
            {running ? '팀이 판단하는 중… (1~3분)' : '지금 실행 + 메일'}
          </Button>
        </CardHeader>
        <CardContent>
          {error && (
            <p className="mb-3 flex items-center gap-2 text-sm text-destructive">
              <AlertCircle className="h-4 w-4" /> {error}
            </p>
          )}
          {loading && <p className="text-sm text-muted-foreground">불러오는 중…</p>}
          {!loading && runs.length === 0 && (
            <p className="text-sm text-muted-foreground">아직 실행 기록이 없습니다. 이 계정을 에이전트 팀에 맡기면 정해진 시각에 돌기 시작합니다.</p>
          )}
          {runs.length > 0 && (
            <div className="flex flex-wrap gap-2">
              {runs.map((r) => (
                <button
                  key={r.id}
                  onClick={() => open(r.id)}
                  className={cn(
                    'rounded-md border px-3 py-1.5 text-left text-xs hover:bg-muted',
                    selected?.id === r.id && 'border-primary bg-primary/5',
                  )}
                >
                  <div className="font-medium">
                    {time(r.ranAt)} {r.trigger === 'MANUAL' ? '(수동)' : ''}
                    {r.mailed && <Mail className="ml-1 inline h-3 w-3" />}
                  </div>
                  <div className="text-muted-foreground">실행 {r.actionsApplied}건</div>
                </button>
              ))}
            </div>
          )}
        </CardContent>
      </Card>

      {selected && (
        <>
          <Card>
            <CardHeader>
              <CardTitle className="text-base">총괄 판단 · {time(selected.ranAt)}</CardTitle>
              <CardDescription>
                {selected.summary}
                {!selected.aiUsed && ' · AI 판단 없이 규칙만 적용'}
                {selected.mailNote && ` · 메일: ${selected.mailNote}`}
              </CardDescription>
            </CardHeader>
            <CardContent className="space-y-4 text-sm">
              <p className="whitespace-pre-line leading-relaxed">{director?.summary}</p>
              <div>
                <h3 className="mb-1 font-semibold">실행한 일</h3>
                {selected.actions.length === 0 ? (
                  <p className="text-muted-foreground">이번에는 바꾼 것이 없습니다.</p>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-xs">
                      <thead>
                        <tr>
                          {['구분', '캠페인/그룹', '대상', '변경', '이유', '결과'].map((h) => (
                            <th key={h} className={TH}>{h}</th>
                          ))}
                        </tr>
                      </thead>
                      <tbody>
                        {selected.actions.map((a, i) => (
                          <tr key={i}>
                            <td className={TD}>{a.type}</td>
                            <td className={TD}>{a.campaign}</td>
                            <td className={TD}>{a.target}</td>
                            <td className={cn(TD, 'whitespace-nowrap')}>{a.before} → {a.after}</td>
                            <td className={TD}>{a.reason}</td>
                            <td className={TD}>
                              <Badge variant={a.status === '반영됨' ? 'default' : a.status === '실패' ? 'destructive' : 'secondary'}>{a.status}</Badge>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>
              {selected.todo.length > 0 && (
                <div>
                  <h3 className="mb-1 font-semibold">운영자가 해야 할 일</h3>
                  <ol className="list-decimal space-y-1 pl-5">
                    {selected.todo.map((t, i) => <li key={i}>{t}</li>)}
                  </ol>
                </div>
              )}
            </CardContent>
          </Card>

          {selected.campaigns.map((f) => (
            <CampaignCard key={f.nccCampaignId} f={f} advice={selected.budget.find((b) => b.nccCampaignId === f.nccCampaignId)} />
          ))}

          <div className="grid gap-4 lg:grid-cols-3">
            {teams.map((t) => (
              <Card key={t.team}>
                <CardHeader>
                  <CardTitle className="text-base">{t.team}</CardTitle>
                  <CardDescription>{t.summary}</CardDescription>
                </CardHeader>
                <CardContent>
                  <ul className="list-disc space-y-1 pl-5 text-sm">
                    {t.points.map((p, i) => <li key={i}>{p}</li>)}
                  </ul>
                </CardContent>
              </Card>
            ))}
          </div>
        </>
      )}
    </div>
  )
}

function CampaignCard({ f, advice }: { f: AgentCampaignFacts; advice?: AgentRunResult['budget'][number] }) {
  const rows: [string, AgentTotals][] = [
    ['오늘(지금까지)', f.today],
    ['어제', f.yesterday],
    ['최근 7일', f.last7],
    ['최근 14일', f.last14],
    ['이번 달', f.month],
  ]
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-base">{f.name}</CardTitle>
        <CardDescription>
          일예산 {won(f.dailyBudget)} · 목표 전환당 비용 {won(f.targetCpa)}({f.targetCpaSource}) · 누적 문의 {f.leadsTotal}건
          {f.leadsTrackingSince ? ` (수집 시작 ${time(f.leadsTrackingSince)})` : ' (아직 수집된 문의 없음)'}
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-4 text-sm">
        {advice && (
          <div className={cn('rounded-md border-l-4 bg-muted/40 p-3', advice.verdict === '축소' ? 'border-destructive' : advice.verdict === '확대' ? 'border-green-600' : 'border-muted-foreground')}>
            <b>자금관리팀: {advice.verdict}</b> — 일예산 {won(advice.currentDailyBudget)} → {won(advice.recommendedDailyBudget)}
            <p className="mt-1 text-muted-foreground">{advice.reason}</p>
          </div>
        )}
        <div className="overflow-x-auto">
          <table className="w-full text-xs">
            <thead>
              <tr>{['기간', '광고비', '노출', '클릭', 'CPC', '문의', '네이버 전환', '전환당 비용'].map((h) => <th key={h} className={TH}>{h}</th>)}</tr>
            </thead>
            <tbody>
              {rows.map(([label, t]) => {
                const results = Math.max(t.leads, t.conversions)
                return (
                  <tr key={label}>
                    <td className={TD}>{label}</td>
                    <td className={TDR}>{won(t.cost)}</td>
                    <td className={TDR}>{num(t.imp)}</td>
                    <td className={TDR}>{num(t.clk)}</td>
                    <td className={TDR}>{t.clk > 0 ? won(t.cost / t.clk) : '-'}</td>
                    <td className={TDR}>{t.leads}</td>
                    <td className={TDR}>{t.conversions}</td>
                    <td className={TDR}>{results > 0 ? won(t.cost / results) : '-'}</td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
        <p className="text-xs text-muted-foreground">
          광고비 시간대(7일): 새벽 {f.hours.night}% · 오전 {f.hours.morning}% · 오후 {f.hours.afternoon}% · 저녁 {f.hours.evening}% · 모바일 {f.hours.mobile}%
        </p>
        {f.competitors.length > 0 && (
          <div className="overflow-x-auto">
            <h3 className="mb-1 font-semibold">경쟁 지표 (모바일, 네이버 제공값)</h3>
            <table className="w-full text-xs">
              <thead>
                <tr>{['키워드', '월 검색수', '경쟁 정도', '1위 입찰가', '3위', '5위', '지난번 1위 대비'].map((h) => <th key={h} className={TH}>{h}</th>)}</tr>
              </thead>
              <tbody>
                {f.competitors.map((c) => (
                  <tr key={c.keyword}>
                    <td className={TD}>{c.keyword}</td>
                    <td className={TDR}>{num(c.monthlySearches)}</td>
                    <td className={TD}>{c.competition}</td>
                    <td className={TDR}>{won(c.rank1Bid)}</td>
                    <td className={TDR}>{won(c.rank3Bid)}</td>
                    <td className={TDR}>{won(c.rank5Bid)}</td>
                    <td className={TD}>
                      {c.previousRank1Bid <= 0 ? '첫 기록' : c.rank1Bid === c.previousRank1Bid ? '변동 없음' : `${c.rank1Bid > c.previousRank1Bid ? '+' : ''}${num(c.rank1Bid - c.previousRank1Bid)}원`}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <div className="overflow-x-auto">
          <h3 className="mb-1 font-semibold">키워드 (최근 14일, 광고비 순)</h3>
          <table className="w-full text-xs">
            <thead>
              <tr>{['키워드', '광고그룹', '상태', '입찰가', '노출', '클릭', 'CPC', '광고비', '평균순위', '문의'].map((h) => <th key={h} className={TH}>{h}</th>)}</tr>
            </thead>
            <tbody>
              {f.keywords.slice(0, 40).map((k) => (
                <tr key={k.nccKeywordId}>
                  <td className={TD}>{k.keyword}</td>
                  <td className={TD}>{k.adgroup}</td>
                  <td className={TD}>{k.status?.includes('PAUSED') ? '꺼짐' : '켜짐'}</td>
                  <td className={TDR}>{num(k.bid)}</td>
                  <td className={TDR}>{num(k.imp)}</td>
                  <td className={TDR}>{num(k.clk)}</td>
                  <td className={TDR}>{k.clk > 0 ? num(Math.round(k.cost / k.clk)) : '-'}</td>
                  <td className={TDR}>{num(k.cost)}</td>
                  <td className={TDR}>{k.avgRank > 0 ? k.avgRank : '-'}</td>
                  <td className={TDR}>{k.leads}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {f.dataNotes.length > 0 && (
          <ul className="list-disc pl-5 text-xs text-muted-foreground">{f.dataNotes.map((n, i) => <li key={i}>{n}</li>)}</ul>
        )}
      </CardContent>
    </Card>
  )
}
