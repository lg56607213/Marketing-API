import { Fragment, useCallback, useEffect, useMemo, useState } from 'react'
import { AlertCircle, ChevronDown, ChevronRight, Download, Receipt, Search } from 'lucide-react'
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { keywordDailyApi, keywordHourlyApi } from '@/services/api'
import type { KeywordDailyDetail, KeywordHourly } from '@/types'
import { AdScopeBar } from '@/components/ads/AdScopeBar'
import { useAdScopeStore } from '@/store/adScopeStore'
import { cn } from '@/lib/utils'

/**
 * 키워드별 광고비: 기간을 골라 어떤 키워드가 얼마에 입찰돼서 몇 번 노출·클릭되고 광고비가 얼마 나갔는지 본다.
 * 키워드를 누르면 날짜별 실적과 그 기간에 바뀐 입찰가가 펼쳐진다.
 */

type SortKey = 'salesAmt' | 'clkCnt' | 'impCnt' | 'bidAmt' | 'cpc' | 'keyword'
type StatusFilter = 'running' | 'all'

const num = (v: number) => v.toLocaleString()
const won = (v: number) => `${Math.round(v).toLocaleString()}원`
const MAX_DAYS = 92

/** 한국 날짜 (YYYY-MM-DD) */
function kst(offsetDays = 0) {
  return new Date(Date.now() + 9 * 3600_000 + offsetDays * 86400_000).toISOString().slice(0, 10)
}
function monthStart(monthsAgo: number) {
  const [y, m] = kst().split('-').map(Number)
  return new Date(Date.UTC(y, m - 1 - monthsAgo, 1)).toISOString().slice(0, 10)
}
function monthEnd(monthsAgo: number) {
  const [y, m] = monthStart(monthsAgo).split('-').map(Number)
  return new Date(Date.UTC(y, m, 0)).toISOString().slice(0, 10)
}
function daysBetween(a: string, b: string) {
  return Math.round((Date.parse(b) - Date.parse(a)) / 86400_000) + 1
}

const PRESETS: { key: string; label: string; range: () => [string, string] }[] = [
  { key: 'yesterday', label: '어제', range: () => [kst(-1), kst(-1)] },
  { key: '7', label: '최근 7일', range: () => [kst(-7), kst(-1)] },
  { key: '14', label: '최근 14일', range: () => [kst(-14), kst(-1)] },
  { key: '30', label: '최근 30일', range: () => [kst(-30), kst(-1)] },
  { key: 'thisMonth', label: '이번 달', range: () => [monthStart(0), kst(-1) < monthStart(0) ? monthStart(0) : kst(-1)] },
  { key: 'lastMonth', label: '지난 달', range: () => [monthStart(1), monthEnd(1)] },
]

function statusBadge(status: string | null) {
  if (status === 'ELIGIBLE') return <Badge variant="outline" className="text-[10px] text-emerald-600">운영 중</Badge>
  if (status === 'DELETED') return <Badge variant="outline" className="text-[10px] text-muted-foreground">삭제됨</Badge>
  if (status === 'PAUSED') return <Badge variant="outline" className="text-[10px] text-amber-600">중지</Badge>
  return <Badge variant="outline" className="text-[10px] text-muted-foreground">{status ?? '-'}</Badge>
}

const cpcOf = (r: { clkCnt: number; salesAmt: number }) => (r.clkCnt > 0 ? r.salesAmt / r.clkCnt : 0)

interface Section {
  key: string
  name: string
  rows: KeywordHourly[]
}

export function KeywordCostPage() {
  const { accountId, campaignId } = useAdScopeStore()
  const [preset, setPreset] = useState('7')
  const [[since, until], setRange] = useState<[string, string]>(() => PRESETS[1].range())
  const [rows, setRows] = useState<KeywordHourly[]>([])
  const [query, setQuery] = useState('')
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('running')
  const [onlyShown, setOnlyShown] = useState(false)
  const [sort, setSort] = useState<{ key: SortKey; desc: boolean }>({ key: 'salesAmt', desc: true })
  const [open, setOpen] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const rangeError =
    !since || !until ? '기간을 입력해 주세요.'
      : since > until ? '시작일이 종료일보다 늦습니다.'
        : daysBetween(since, until) > MAX_DAYS ? `기간은 최대 ${MAX_DAYS}일까지 볼 수 있습니다.`
          : null

  const load = useCallback(async () => {
    if (!accountId || rangeError) return
    setLoading(true)
    setError(null)
    try {
      setRows(await keywordHourlyApi.list({ since, until, campaignId }))
    } catch {
      setRows([])
      setError('키워드별 광고비를 불러오지 못했습니다.')
    } finally {
      setLoading(false)
    }
  }, [accountId, campaignId, since, until, rangeError])

  useEffect(() => {
    void load()
    setOpen(null)
  }, [load])

  const visible = useMemo(() => {
    const q = query.trim().replace(/\s+/g, '').toLowerCase()
    return rows.filter(
      (r) =>
        (statusFilter === 'all' || r.status === 'ELIGIBLE' || r.impCnt > 0) &&
        (!onlyShown || r.impCnt > 0) &&
        (!q || (r.keyword ?? '').replace(/\s+/g, '').toLowerCase().includes(q) ||
          (r.adgroupName ?? '').toLowerCase().includes(q))
    )
  }, [rows, query, statusFilter, onlyShown])

  const sections = useMemo<Section[]>(() => {
    const value = (r: KeywordHourly): number | string =>
      sort.key === 'keyword' ? r.keyword ?? '' : sort.key === 'cpc' ? cpcOf(r) : sort.key === 'bidAmt' ? r.bidAmt ?? 0 : r[sort.key]
    const cmp = (a: KeywordHourly, b: KeywordHourly) => {
      const x = value(a)
      const y = value(b)
      const c = typeof x === 'string' ? x.localeCompare(String(y), 'ko') : (x as number) - (y as number)
      return (sort.desc ? -c : c) || b.impCnt - a.impCnt
    }
    const map = new Map<string, Section>()
    for (const r of visible) {
      const key = r.nccCampaignId ?? 'none'
      let s = map.get(key)
      if (!s) {
        s = { key, name: r.campaignName ?? '캠페인 미확인', rows: [] }
        map.set(key, s)
      }
      s.rows.push(r)
    }
    for (const s of map.values()) s.rows.sort(cmp)
    return [...map.values()]
  }, [visible, sort])

  const total = useMemo(() => sumRows(visible), [visible])

  const choosePreset = (key: string) => {
    const p = PRESETS.find((x) => x.key === key)
    if (!p) return
    setPreset(key)
    setRange(p.range())
  }
  const setDate = (which: 0 | 1, v: string) => {
    setPreset('custom')
    setRange(which === 0 ? [v, until] : [since, v])
  }
  const toggleSort = (key: SortKey) =>
    setSort((s) => (s.key === key ? { key, desc: !s.desc } : { key, desc: key !== 'keyword' }))

  const downloadCsv = () => {
    const head = ['캠페인', '광고그룹', '키워드', '상태', '현재 입찰가', '노출', '클릭', '광고비', '클릭당 비용', '전환']
    const lines = sections.flatMap((s) =>
      s.rows.map((r) => [s.name, r.adgroupName ?? '', r.keyword ?? r.nccKeywordId, r.status ?? '', r.bidAmt ?? '',
        r.impCnt, r.clkCnt, r.salesAmt, Math.round(cpcOf(r)), r.convCnt])
    )
    const csv = [head, ...lines].map((l) => l.map((c) => `"${String(c).replace(/"/g, '""')}"`).join(',')).join('\r\n')
    const url = URL.createObjectURL(new Blob(['﻿' + csv], { type: 'text/csv;charset=utf-8' }))
    const a = document.createElement('a')
    a.href = url
    a.download = `키워드별광고비_${since}_${until}.csv`
    a.click()
    URL.revokeObjectURL(url)
  }

  return (
    <div className="space-y-5">
      <AdScopeBar />

      <Card>
        <CardContent className="space-y-3 p-4">
          <div className="flex flex-wrap items-end gap-3">
            <div className="flex flex-wrap gap-1">
              {PRESETS.map((p) => (
                <Button key={p.key} size="sm" className="h-8 text-xs" variant={preset === p.key ? 'default' : 'outline'}
                  onClick={() => choosePreset(p.key)}>
                  {p.label}
                </Button>
              ))}
            </div>
            <div className="flex items-end gap-2">
              <div className="space-y-1">
                <Label htmlFor="kc-since" className="text-xs text-muted-foreground">시작일</Label>
                <Input id="kc-since" type="date" value={since} max={until} onChange={(e) => setDate(0, e.target.value)} className="h-8 w-36 text-xs" />
              </div>
              <span className="pb-1.5 text-muted-foreground">~</span>
              <div className="space-y-1">
                <Label htmlFor="kc-until" className="text-xs text-muted-foreground">종료일</Label>
                <Input id="kc-until" type="date" value={until} min={since} max={kst()} onChange={(e) => setDate(1, e.target.value)} className="h-8 w-36 text-xs" />
              </div>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-2 h-4 w-4 text-muted-foreground" />
              <Input value={query} onChange={(e) => setQuery(e.target.value)} placeholder="키워드·광고그룹 검색" aria-label="키워드 검색" className="h-8 w-56 pl-8 text-xs" />
            </div>
            <Button size="sm" className="h-8 text-xs" variant={statusFilter === 'running' ? 'default' : 'outline'} onClick={() => setStatusFilter('running')}>
              운영 중 + 기간 중 노출된 것
            </Button>
            <Button size="sm" className="h-8 text-xs" variant={statusFilter === 'all' ? 'default' : 'outline'} onClick={() => setStatusFilter('all')}>
              중지·삭제 포함 전체
            </Button>
            <Button size="sm" className="h-8 text-xs" variant={onlyShown ? 'default' : 'outline'} onClick={() => setOnlyShown((v) => !v)}>
              노출된 키워드만
            </Button>
            <Button size="sm" variant="outline" className="ml-auto h-8 gap-1.5 text-xs" onClick={downloadCsv} disabled={visible.length === 0}>
              <Download className="h-3.5 w-3.5" /> 엑셀(CSV) 받기
            </Button>
          </div>
          <p className="text-xs text-muted-foreground">
            {since} ~ {until} ({rangeError ? '-' : `${daysBetween(since, until)}일`}) 네이버 리포트 기준. 리포트는 하루 늦게 들어오므로 오늘 실적은 내일 보입니다.
            입찰가는 지금 설정된 값이고, 키워드를 누르면 날짜별 실적과 기간 중 바뀐 입찰가를 볼 수 있습니다.
          </p>
        </CardContent>
      </Card>

      {(rangeError || error) && (
        <div className="flex items-center gap-2 rounded-md border border-destructive/30 bg-destructive/5 px-4 py-3 text-sm text-destructive">
          <AlertCircle className="h-4 w-4 shrink-0" /> {rangeError ?? error}
        </div>
      )}

      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
        <Stat label="노출" value={num(total.impCnt)} />
        <Stat label="클릭" value={num(total.clkCnt)} />
        <Stat label="광고비" value={won(total.salesAmt)} strong />
        <Stat label="클릭당 비용(실제)" value={total.clkCnt > 0 ? won(total.salesAmt / total.clkCnt) : '-'} />
        <Stat label="전환(문의)" value={num(total.convCnt)} />
      </div>

      {!loading && sections.length === 0 && !error && !rangeError && (
        <div className="py-14 text-center text-muted-foreground">
          <Receipt className="mx-auto mb-3 h-10 w-10 opacity-30" />
          <p className="text-sm">조건에 맞는 키워드가 없습니다.</p>
        </div>
      )}

      {sections.map((s) => (
        <CampaignTable key={s.key} section={s} sort={sort} onSort={toggleSort} open={open} onOpen={setOpen}
          since={since} until={until} loading={loading} />
      ))}
    </div>
  )
}

function sumRows(rows: KeywordHourly[]) {
  return rows.reduce(
    (a, r) => ({ impCnt: a.impCnt + r.impCnt, clkCnt: a.clkCnt + r.clkCnt, salesAmt: a.salesAmt + r.salesAmt, convCnt: a.convCnt + r.convCnt }),
    { impCnt: 0, clkCnt: 0, salesAmt: 0, convCnt: 0 }
  )
}

function Stat({ label, value, strong }: { label: string; value: string; strong?: boolean }) {
  return (
    <Card>
      <CardContent className="p-4">
        <p className="text-[11px] text-muted-foreground">{label}</p>
        <p className={cn('text-lg font-semibold tabular-nums', strong && 'text-amber-600')}>{value}</p>
      </CardContent>
    </Card>
  )
}

function SortTh({ k, label, left, sort, onSort }: {
  k: SortKey
  label: string
  left?: boolean
  sort: { key: SortKey; desc: boolean }
  onSort: (k: SortKey) => void
}) {
  return (
    <th className={cn('cursor-pointer select-none px-3 py-2.5 font-semibold hover:text-foreground', left ? 'text-left' : 'text-right')}
      onClick={() => onSort(k)}>
      {label}{sort.key === k ? (sort.desc ? ' ▼' : ' ▲') : ''}
    </th>
  )
}

function CampaignTable({ section, sort, onSort, open, onOpen, since, until, loading }: {
  section: Section
  sort: { key: SortKey; desc: boolean }
  onSort: (k: SortKey) => void
  open: string | null
  onOpen: (id: string | null) => void
  since: string
  until: string
  loading: boolean
}) {
  const t = sumRows(section.rows)
  const spent = section.rows.filter((r) => r.salesAmt > 0).length
  const th = { sort, onSort }
  return (
    <Card className={cn(loading && 'opacity-60')}>
      <CardHeader className="pb-3">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <CardTitle className="text-base">{section.name}</CardTitle>
            <CardDescription className="text-xs">키워드 {section.rows.length}개 · 광고비가 나간 키워드 {spent}개</CardDescription>
          </div>
          <div className="flex flex-wrap gap-4 text-xs">
            <span>노출 <b className="text-sm">{num(t.impCnt)}</b></span>
            <span>클릭 <b className="text-sm">{num(t.clkCnt)}</b></span>
            <span>광고비 <b className="text-sm text-amber-600">{won(t.salesAmt)}</b></span>
            <span>전환 <b className="text-sm">{num(t.convCnt)}</b></span>
          </div>
        </div>
      </CardHeader>
      <CardContent className="p-0">
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead>
              <tr className="bg-muted/40 text-xs text-muted-foreground">
                <SortTh k="keyword" label="키워드" left {...th} />
                <th className="px-3 py-2.5 text-left font-semibold">상태</th>
                <SortTh k="bidAmt" label="현재 입찰가" {...th} />
                <SortTh k="impCnt" label="노출" {...th} />
                <SortTh k="clkCnt" label="클릭" {...th} />
                <SortTh k="salesAmt" label="광고비" {...th} />
                <SortTh k="cpc" label="클릭당 비용" {...th} />
                <th className="px-3 py-2.5 text-right font-semibold">전환</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {section.rows.map((r) => {
                const isOpen = open === r.nccKeywordId
                return (
                  <Fragment key={r.nccKeywordId}>
                    <tr className={cn('cursor-pointer hover:bg-muted/20', r.status !== 'ELIGIBLE' && 'text-muted-foreground', isOpen && 'bg-muted/30')}
                      onClick={() => onOpen(isOpen ? null : r.nccKeywordId)}>
                      <td className="px-3 py-2">
                        <div className="flex items-center gap-1.5">
                          {isOpen ? <ChevronDown className="h-3.5 w-3.5 shrink-0" /> : <ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-50" />}
                          <div>
                            <div className="font-medium">{r.keyword ?? r.nccKeywordId}</div>
                            {r.adgroupName && <div className="text-[10px] text-muted-foreground">{r.adgroupName}</div>}
                          </div>
                        </div>
                      </td>
                      <td className="px-3 py-2">{statusBadge(r.status)}</td>
                      <td className="px-3 py-2 text-right tabular-nums">{r.bidAmt != null ? won(r.bidAmt) : '-'}</td>
                      <td className="px-3 py-2 text-right tabular-nums">{num(r.impCnt)}</td>
                      <td className="px-3 py-2 text-right tabular-nums font-medium">{num(r.clkCnt)}</td>
                      <td className={cn('px-3 py-2 text-right tabular-nums font-semibold', r.salesAmt > 0 && 'text-amber-600')}>{won(r.salesAmt)}</td>
                      <td className="px-3 py-2 text-right tabular-nums">{r.clkCnt > 0 ? won(cpcOf(r)) : '-'}</td>
                      <td className="px-3 py-2 text-right tabular-nums">{num(r.convCnt)}</td>
                    </tr>
                    {isOpen && (
                      <tr>
                        <td colSpan={8} className="bg-muted/10 px-6 py-4">
                          <KeywordDetail keywordId={r.nccKeywordId} since={since} until={until} />
                        </td>
                      </tr>
                    )}
                  </Fragment>
                )
              })}
              <tr className="bg-muted/30 text-xs font-semibold">
                <td className="px-3 py-2" colSpan={3}>합계</td>
                <td className="px-3 py-2 text-right tabular-nums">{num(t.impCnt)}</td>
                <td className="px-3 py-2 text-right tabular-nums">{num(t.clkCnt)}</td>
                <td className="px-3 py-2 text-right tabular-nums">{won(t.salesAmt)}</td>
                <td className="px-3 py-2 text-right tabular-nums">{t.clkCnt > 0 ? won(t.salesAmt / t.clkCnt) : '-'}</td>
                <td className="px-3 py-2 text-right tabular-nums">{num(t.convCnt)}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </CardContent>
    </Card>
  )
}

function KeywordDetail({ keywordId, since, until }: { keywordId: string; since: string; until: string }) {
  const [data, setData] = useState<KeywordDailyDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [allDays, setAllDays] = useState(false)

  useEffect(() => {
    let alive = true
    setData(null)
    setError(null)
    keywordDailyApi
      .detail(keywordId, since, until)
      .then((d) => {
        if (alive) setData(d)
      })
      .catch(() => {
        if (alive) setError('날짜별 실적을 불러오지 못했습니다.')
      })
    return () => {
      alive = false
    }
  }, [keywordId, since, until])

  if (error) return <p className="text-xs text-destructive">{error}</p>
  if (!data) return <p className="text-xs text-muted-foreground">불러오는 중...</p>

  const days = [...data.days].reverse()
  const shown = allDays ? days : days.filter((d) => d.impCnt > 0 || d.salesAmt > 0)

  return (
    <div className="grid gap-5 lg:grid-cols-2">
      <div>
        <div className="mb-2 flex items-center justify-between">
          <p className="text-xs font-semibold">날짜별 실적</p>
          <button type="button" className="text-[11px] text-primary underline-offset-2 hover:underline" onClick={() => setAllDays((v) => !v)}>
            {allDays ? '노출 있는 날만' : '모든 날짜 보기'}
          </button>
        </div>
        {shown.length === 0 ? (
          <p className="text-xs text-muted-foreground">이 기간에는 노출이 없었습니다.</p>
        ) : (
          <table className="w-full text-xs">
            <thead>
              <tr className="text-muted-foreground">
                <th className="py-1 text-left font-medium">날짜</th>
                <th className="py-1 text-right font-medium">노출</th>
                <th className="py-1 text-right font-medium">클릭</th>
                <th className="py-1 text-right font-medium">광고비</th>
                <th className="py-1 text-right font-medium">클릭당</th>
                <th className="py-1 text-right font-medium">전환</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {shown.map((d) => (
                <tr key={d.date}>
                  <td className="py-1">{d.date}</td>
                  <td className="py-1 text-right tabular-nums">{num(d.impCnt)}</td>
                  <td className="py-1 text-right tabular-nums">{num(d.clkCnt)}</td>
                  <td className="py-1 text-right tabular-nums">{won(d.salesAmt)}</td>
                  <td className="py-1 text-right tabular-nums">{d.clkCnt > 0 ? won(d.salesAmt / d.clkCnt) : '-'}</td>
                  <td className="py-1 text-right tabular-nums">{num(d.convCnt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
      <div>
        <p className="mb-2 text-xs font-semibold">
          입찰가 변경 <span className="font-normal text-muted-foreground">(현재 {data.currentBid != null ? won(data.currentBid) : '-'})</span>
        </p>
        {data.bidChanges.length === 0 ? (
          <p className="text-xs text-muted-foreground">
            이 기간에 마케팅 에이전트가 바꾼 입찰가가 없습니다. 네이버 광고 관리에서 직접 바꾼 내역은 여기에 나오지 않습니다.
          </p>
        ) : (
          <ul className="space-y-1.5 text-xs">
            {[...data.bidChanges].reverse().map((c, i) => (
              <li key={i} className="flex flex-wrap items-baseline gap-x-2">
                <span className="tabular-nums text-muted-foreground">{c.at ? c.at.replace('T', ' ').slice(0, 16) : '-'}</span>
                <span className="tabular-nums font-medium">
                  {c.before != null ? won(c.before) : '-'} → {c.after != null ? won(c.after) : '-'}
                </span>
                <Badge variant="outline" className="text-[10px]">{c.source}</Badge>
                {c.reason && <span className="w-full text-[11px] text-muted-foreground">{c.reason}</span>}
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  )
}
