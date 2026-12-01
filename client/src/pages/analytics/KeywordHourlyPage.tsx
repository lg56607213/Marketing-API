import { useCallback, useEffect, useMemo, useState } from 'react'
import { AlertCircle, Clock } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { keywordHourlyApi } from '@/services/api'
import type { KeywordHourly } from '@/types'
import { AdScopeBar } from '@/components/ads/AdScopeBar'
import { useAdScopeStore } from '@/store/adScopeStore'
import { cn } from '@/lib/utils'

type Metric = 'clk' | 'imp' | 'cost' | 'conv'
type Device = '' | 'P' | 'M'
type StatusFilter = 'running' | 'all'

const HOURS = Array.from({ length: 24 }, (_, h) => h)
const num = (v: number) => v.toLocaleString()
const won = (v: number) => `${Math.round(v).toLocaleString()}원`

const METRICS: { key: Metric; label: string }[] = [
  { key: 'clk', label: '클릭' },
  { key: 'imp', label: '노출' },
  { key: 'cost', label: '광고비' },
  { key: 'conv', label: '전환' },
]
const PERIODS = [
  { days: 1, label: '어제' },
  { days: 7, label: '최근 7일' },
  { days: 14, label: '최근 14일' },
  { days: 30, label: '최근 30일' },
]
const DEVICES: { key: Device; label: string }[] = [
  { key: '', label: '전체 기기' },
  { key: 'M', label: '모바일' },
  { key: 'P', label: 'PC' },
]

/** 한국 날짜 기준 n일 전 (YYYY-MM-DD) */
function daysAgo(n: number) {
  const d = new Date(Date.now() + 9 * 3600_000 - n * 86400_000)
  return d.toISOString().slice(0, 10)
}

function hourly(row: KeywordHourly, metric: Metric) {
  return metric === 'clk' ? row.hourlyClk : metric === 'imp' ? row.hourlyImp : metric === 'cost' ? row.hourlyCost : row.hourlyConv
}

function fmt(metric: Metric, v: number) {
  return metric === 'cost' ? won(v) : num(v)
}

/** 칸 안에 들어갈 짧은 숫자. 광고비는 천 원 단위 */
function short(metric: Metric, v: number) {
  if (v <= 0) return ''
  return metric === 'cost' ? `${Math.round(v / 1000)}k` : String(v)
}

function statusBadge(status: string | null) {
  if (status === 'ELIGIBLE') return <Badge variant="outline" className="text-[10px] text-emerald-600">운영 중</Badge>
  if (status === 'DELETED') return <Badge variant="outline" className="text-[10px] text-muted-foreground">삭제됨</Badge>
  return <Badge variant="outline" className="text-[10px] text-amber-600">{status === 'PAUSED' ? '중지' : status ?? '-'}</Badge>
}

/** 0 이면 빈칸, 값이 클수록 진한 파랑 */
function heat(value: number, max: number) {
  if (value <= 0 || max <= 0) return undefined
  const alpha = 0.12 + 0.78 * Math.sqrt(value / max)
  return { backgroundColor: `rgba(37, 99, 235, ${alpha.toFixed(2)})`, color: alpha > 0.55 ? 'white' : undefined }
}

interface Section {
  key: string
  name: string
  rows: KeywordHourly[]
  totals: number[]
}

export function KeywordHourlyPage() {
  const { accountId, campaignId } = useAdScopeStore()
  const [rows, setRows] = useState<KeywordHourly[]>([])
  const [days, setDays] = useState(7)
  const [device, setDevice] = useState<Device>('')
  const [metric, setMetric] = useState<Metric>('clk')
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('running')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const load = useCallback(async () => {
    if (!accountId) return
    setLoading(true)
    setError(null)
    try {
      setRows(await keywordHourlyApi.list({ since: daysAgo(days), until: daysAgo(1), device, campaignId }))
    } catch {
      setRows([])
      setError('키워드 시간대별 유입을 불러오지 못했습니다.')
    } finally {
      setLoading(false)
    }
  }, [accountId, campaignId, days, device])

  useEffect(() => {
    void load()
  }, [load])

  const visible = useMemo(
    () => rows.filter((r) => (statusFilter === 'all' ? true : r.status === 'ELIGIBLE')),
    [rows, statusFilter]
  )

  const sections = useMemo<Section[]>(() => {
    const map = new Map<string, Section>()
    for (const r of visible) {
      const key = r.nccCampaignId ?? 'none'
      let s = map.get(key)
      if (!s) {
        s = { key, name: r.campaignName ?? '캠페인 미확인', rows: [], totals: new Array(24).fill(0) }
        map.set(key, s)
      }
      const section = s
      section.rows.push(r)
      hourly(r, metric).forEach((v, h) => (section.totals[h] += v))
    }
    const total = (r: KeywordHourly) => hourly(r, metric).reduce((x, y) => x + y, 0)
    for (const s of map.values()) {
      s.rows.sort((a, b) => total(b) - total(a) || b.impCnt - a.impCnt)
    }
    return [...map.values()]
  }, [visible, metric])

  const hiddenCount = rows.length - visible.length

  return (
    <div className="space-y-6">
      <AdScopeBar />

      <div className="flex flex-wrap items-center gap-2">
        <ToggleGroup items={PERIODS.map((p) => ({ key: p.days, label: p.label }))} value={days} onChange={setDays} />
        <ToggleGroup items={DEVICES} value={device} onChange={setDevice} />
        <ToggleGroup items={METRICS} value={metric} onChange={setMetric} />
        <ToggleGroup
          items={[
            { key: 'running' as StatusFilter, label: '운영 중만' },
            { key: 'all' as StatusFilter, label: '중지·삭제 포함' },
          ]}
          value={statusFilter}
          onChange={setStatusFilter}
        />
      </div>
      <p className="text-xs text-muted-foreground">
        {daysAgo(days)} ~ {daysAgo(1)} 네이버 시간대별 리포트 기준입니다. 리포트는 하루 늦게 들어오므로 오늘 유입은 내일 보입니다.
        {statusFilter === 'running' && hiddenCount > 0 && ` 중지·삭제 키워드 ${hiddenCount}개는 숨겼습니다.`}
      </p>

      {error && (
        <div className="flex items-center gap-2 rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
          <AlertCircle className="h-4 w-4 shrink-0" /> {error}
        </div>
      )}

      {!loading && sections.length === 0 && !error && (
        <div className="py-14 text-center text-muted-foreground">
          <Clock className="mx-auto mb-3 h-10 w-10 opacity-30" />
          <p className="text-sm">표시할 키워드가 없습니다.</p>
        </div>
      )}

      {sections.map((section) => (
        <SectionCard key={section.key} section={section} metric={metric} loading={loading} />
      ))}
    </div>
  )
}

function ToggleGroup<T extends string | number>({
  items,
  value,
  onChange,
}: {
  items: { key: T; label: string }[]
  value: T
  onChange: (v: T) => void
}) {
  return (
    <div className="flex gap-1">
      {items.map((item) => (
        <Button
          key={String(item.key) || 'all'}
          size="sm"
          className="h-8 text-xs"
          variant={value === item.key ? 'default' : 'outline'}
          onClick={() => onChange(item.key)}
        >
          {item.label}
        </Button>
      ))}
    </div>
  )
}

function SectionCard({ section, metric, loading }: { section: Section; metric: Metric; loading: boolean }) {
  const sum = (pick: (r: KeywordHourly) => number) => section.rows.reduce((acc, r) => acc + pick(r), 0)
  const clk = sum((r) => r.clkCnt)
  const imp = sum((r) => r.impCnt)
  const cost = sum((r) => r.salesAmt)
  const conv = sum((r) => r.convCnt)
  const clicked = section.rows.filter((r) => r.clkCnt > 0).length
  const totalMax = Math.max(...section.totals)
  const peak = totalMax > 0 ? section.totals.indexOf(totalMax) : -1
  const cellMax = Math.max(0, ...section.rows.flatMap((r) => hourly(r, metric)))
  const metricLabel = METRICS.find((m) => m.key === metric)?.label

  return (
    <Card className={cn(loading && 'opacity-60')}>
      <CardHeader className="pb-3">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <CardTitle className="text-base">{section.name}</CardTitle>
            <CardDescription className="text-xs">
              키워드 {section.rows.length}개 · 클릭이 있었던 키워드 {clicked}개
              {peak >= 0 && ` · ${metricLabel}이 가장 많은 시간 ${peak}시`}
            </CardDescription>
          </div>
          <div className="flex flex-wrap gap-4 text-xs">
            <span>노출 <b className="text-sm">{num(imp)}</b></span>
            <span>클릭 <b className="text-sm">{num(clk)}</b></span>
            <span>광고비 <b className="text-sm">{won(cost)}</b></span>
            <span>전환 <b className="text-sm">{num(conv)}</b></span>
            <span>클릭당 <b className="text-sm">{clk > 0 ? won(cost / clk) : '-'}</b></span>
          </div>
        </div>
      </CardHeader>
      <CardContent className="p-0">
        <div className="overflow-x-auto">
          <table className="w-full border-collapse text-xs">
            <thead>
              <tr className="bg-muted/40 text-muted-foreground">
                <th className="sticky left-0 z-10 min-w-[180px] bg-muted px-4 py-2 text-left font-semibold">키워드</th>
                <th className="px-2 py-2 text-left font-semibold">상태</th>
                <th className="px-2 py-2 text-right font-semibold">입찰가</th>
                <th className="px-2 py-2 text-right font-semibold">노출</th>
                <th className="px-2 py-2 text-right font-semibold">클릭</th>
                <th className="px-2 py-2 text-right font-semibold">광고비</th>
                <th className="px-2 py-2 text-right font-semibold">전환</th>
                {HOURS.map((h) => (
                  <th key={h} className="w-9 px-0.5 py-2 text-center font-medium">{h}시</th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y">
              <tr className="bg-muted/20 font-semibold">
                <td className="sticky left-0 z-10 bg-muted px-4 py-1.5">시간대 합계</td>
                <td colSpan={6} />
                {section.totals.map((v, h) => (
                  <td key={h} className="px-0.5 py-1.5 text-center tabular-nums" style={heat(v, totalMax)} title={`${h}시 ${fmt(metric, v)}`}>
                    {short(metric, v)}
                  </td>
                ))}
              </tr>
              {section.rows.map((r) => (
                <tr key={r.nccKeywordId} className={cn('hover:bg-muted/20', r.status !== 'ELIGIBLE' && 'text-muted-foreground')}>
                  <td className="sticky left-0 z-10 bg-background px-4 py-1.5">
                    <div className="font-medium">{r.keyword ?? r.nccKeywordId}</div>
                    {r.adgroupName && <div className="text-[10px] text-muted-foreground">{r.adgroupName}</div>}
                  </td>
                  <td className="px-2 py-1.5">{statusBadge(r.status)}</td>
                  <td className="px-2 py-1.5 text-right">{r.bidAmt != null ? num(r.bidAmt) : '-'}</td>
                  <td className="px-2 py-1.5 text-right">{num(r.impCnt)}</td>
                  <td className="px-2 py-1.5 text-right font-medium">{num(r.clkCnt)}</td>
                  <td className="px-2 py-1.5 text-right">{won(r.salesAmt)}</td>
                  <td className="px-2 py-1.5 text-right">{num(r.convCnt)}</td>
                  {hourly(r, metric).map((v, h) => (
                    <td
                      key={h}
                      className="px-0.5 py-1.5 text-center tabular-nums"
                      style={heat(v, cellMax)}
                      title={`${r.keyword ?? ''} ${h}시 — 노출 ${num(r.hourlyImp[h])} · 클릭 ${num(r.hourlyClk[h])} · 광고비 ${won(r.hourlyCost[h])} · 전환 ${num(r.hourlyConv[h])}`}
                    >
                      {short(metric, v)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </CardContent>
    </Card>
  )
}
