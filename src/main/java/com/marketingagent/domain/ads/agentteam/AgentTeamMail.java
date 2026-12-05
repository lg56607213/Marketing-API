package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.ActionRecord;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.BudgetAdvice;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CompetitorFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.KeywordFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.RunResult;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.TeamReport;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 총괄기획자 보고 메일. 담는 것: 총괄 판단·실행한 일·사람이 할 일, 1) 소요 자금 대비 성과, 2) 키워드별 입찰가·노출·클릭·광고비·문의,
 * 3) 마케팅 현황 분석, 4) 경쟁사 동향, 자금관리팀 의견.
 */
@Component
public class AgentTeamMail {

    static final int KEYWORD_ROWS = 30;
    private static final String TH = "padding:6px 8px;background:#f3f4f6;border-bottom:1px solid #e5e7eb;text-align:left;font-weight:700;white-space:nowrap";
    private static final String TD = "padding:6px 8px;border-bottom:1px solid #eef0f3;vertical-align:top";
    private static final String TDR = TD + ";text-align:right;white-space:nowrap";

    private final String publicUrl;

    public AgentTeamMail(@Value("${app.public-url:https://marketagent.co.kr}") String publicUrl) {
        this.publicUrl = publicUrl;
    }

    public record Mail(String subject, String html) {}

    public Mail build(String accountName, RunResult r) {
        long cost7 = r.campaigns().stream().mapToLong(f -> f.last7().cost()).sum();
        long res7 = r.campaigns().stream().mapToLong(f -> f.last7().results()).sum();
        long applied = r.actions().stream().filter(a -> AgentTeamService.APPLIED.equals(a.status())).count();
        String subject = String.format("[마케팅 에이전트 총괄] %s %s 보고 — 7일 광고비 %,d원 · 문의 %d건 · 실행 %d건",
                accountName, r.ranAt().format(DateTimeFormatter.ofPattern("M/d HH시")), cost7, res7, applied);

        StringBuilder h = new StringBuilder();
        h.append("<!doctype html><html><body style=\"margin:0;padding:20px;background:#fff;font-family:'Apple SD Gothic Neo','Malgun Gothic',sans-serif;color:#111827;font-size:14px;line-height:1.6\">");
        h.append("<div style=\"max-width:900px;margin:0 auto\">");
        h.append("<h1 style=\"font-size:20px;margin:0 0 4px\">마케팅 에이전트 팀 — 총괄기획자 보고</h1>");
        h.append("<p style=\"margin:0 0 16px;color:#6b7280\">").append(esc(accountName)).append(" · ")
                .append(r.ranAt().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).append(" 기준")
                .append(r.aiUsed() ? "" : " · AI 판단 없이 규칙만 적용").append("</p>");

        TeamReport director = report(r, "총괄기획자");
        h.append(box("총괄 판단", "<p style=\"margin:0\">" + esc(director != null ? director.summary() : r.summary()) + "</p>"));

        // 실행한 일
        StringBuilder act = new StringBuilder();
        if (r.actions().isEmpty()) {
            act.append("<p style=\"margin:0\">이번에는 바꾼 것이 없습니다.</p>");
        } else {
            act.append(table(new String[] {"구분", "캠페인/그룹", "대상", "변경", "이유", "결과"}));
            for (ActionRecord a : r.actions()) {
                act.append("<tr>").append(td(a.type())).append(td(a.campaign())).append(td(a.target()))
                        .append(td(a.before() + " → " + a.after())).append(td(a.reason())).append(td(a.status())).append("</tr>");
            }
            act.append("</table>");
        }
        h.append(section("실행한 일", act.toString()));

        if (!r.todo().isEmpty()) {
            StringBuilder todo = new StringBuilder("<ol style=\"margin:0;padding-left:20px\">");
            r.todo().forEach(t -> todo.append("<li>").append(esc(t)).append("</li>"));
            h.append(section("운영자가 해야 할 일", todo.append("</ol>").toString()));
        }

        // 1. 소요 자금 대비 성과
        StringBuilder money = new StringBuilder();
        for (CampaignFacts f : r.campaigns()) {
            money.append("<h3 style=\"font-size:15px;margin:14px 0 6px\">").append(esc(f.name())).append("</h3>");
            money.append(table(new String[] {"기간", "광고비", "노출", "클릭", "CPC", "문의", "네이버 전환", "전환당 비용"}));
            row(money, "오늘(지금까지)", f.today());
            row(money, "어제", f.yesterday());
            row(money, "최근 7일", f.last7());
            row(money, "최근 14일", f.last14());
            row(money, "이번 달", f.month());
            money.append("</table>");
            BudgetAdvice a = r.budget().stream().filter(x -> x.nccCampaignId().equals(f.nccCampaignId())).findFirst().orElse(null);
            int days = r.ranAt().toLocalDate().lengthOfMonth() - r.ranAt().getDayOfMonth();
            if (a != null) {
                money.append(String.format("<p style=\"margin:6px 0\"><b>자금관리팀 판단: %s</b> — 일예산 %,d원 → %,d원 · 목표 전환당 비용 %,d원(%s)<br>%s<br>"
                                + "이번 달 남은 %d일 예상 광고비: 지금 일예산 기준 최대 %,d원 / 추천 일예산 기준 최대 %,d원</p>",
                        a.verdict(), a.currentDailyBudget(), a.recommendedDailyBudget(), a.targetCpa(), esc(f.targetCpaSource()),
                        esc(a.reason()), days, a.currentDailyBudget() * days, a.recommendedDailyBudget() * days));
            }
        }
        h.append(section("1. 소요 자금 대비 성과", money.toString()));

        // 2. 키워드별
        StringBuilder kw = new StringBuilder("<p style=\"margin:0 0 6px;color:#6b7280\">최근 14일, 광고비 순. 입찰가는 지금 값입니다.</p>");
        for (CampaignFacts f : r.campaigns()) {
            kw.append("<h3 style=\"font-size:15px;margin:14px 0 6px\">").append(esc(f.name())).append("</h3>");
            kw.append(table(new String[] {"키워드", "광고그룹", "상태", "입찰가", "노출", "클릭", "클릭률", "CPC", "광고비", "평균순위", "문의"}));
            List<KeywordFact> rows = f.keywords().stream().filter(k -> k.imp() > 0 || k.active()).limit(KEYWORD_ROWS).toList();
            for (KeywordFact k : rows) {
                kw.append("<tr>").append(td(k.keyword())).append(td(k.adgroup())).append(td(k.active() ? "켜짐" : "꺼짐"))
                        .append(tdr(String.format("%,d", k.bid()))).append(tdr(String.format("%,d", k.imp())))
                        .append(tdr(String.format("%,d", k.clk())))
                        .append(tdr(k.imp() > 0 ? String.format("%.2f%%", k.clk() * 100.0 / k.imp()) : "-"))
                        .append(tdr(k.clk() > 0 ? String.format("%,d", k.cost() / k.clk()) : "-"))
                        .append(tdr(String.format("%,d", k.cost()))).append(tdr(k.avgRank() > 0 ? String.valueOf(k.avgRank()) : "-"))
                        .append(tdr(String.valueOf(k.leads()))).append("</tr>");
            }
            kw.append("</table>");
            if (f.keywords().size() > rows.size()) {
                kw.append(String.format("<p style=\"margin:4px 0;color:#6b7280\">외 %d개 키워드는 화면에서 볼 수 있습니다.</p>", f.keywords().size() - rows.size()));
            }
        }
        h.append(section("2. 키워드별 입찰가 · 노출 · 클릭 · 광고비", kw.toString()));

        // 3. 마케팅 현황 분석
        StringBuilder now = new StringBuilder();
        teamBlock(now, report(r, "마케팅 기획팀"));
        teamBlock(now, report(r, "마케팅팀"));
        for (CampaignFacts f : r.campaigns()) {
            now.append(String.format("<p style=\"margin:6px 0;color:#374151\">%s 광고비 시간대(7일): 새벽 %.1f%% · 오전 %.1f%% · 오후 %.1f%% · 저녁 %.1f%% · 모바일 %.1f%%</p>",
                    esc(f.name()), f.hours().night(), f.hours().morning(), f.hours().afternoon(), f.hours().evening(), f.hours().mobile()));
        }
        h.append(section("3. 마케팅 현황 분석", now.toString()));

        // 4. 경쟁사 동향
        StringBuilder comp = new StringBuilder("<p style=\"margin:0 0 6px;color:#6b7280\">네이버가 주는 값만 씁니다(모바일 순위별 추정 입찰가, 월 검색수, 경쟁 정도). "
                + "경쟁사 광고비처럼 공개되지 않는 값은 넣지 않았습니다.</p>");
        for (CampaignFacts f : r.campaigns()) {
            if (f.competitors().isEmpty()) {
                continue;
            }
            comp.append("<h3 style=\"font-size:15px;margin:14px 0 6px\">").append(esc(f.name())).append("</h3>");
            comp.append(table(new String[] {"키워드", "월 검색수", "경쟁 정도", "1위 입찰가", "3위", "5위", "지난번 1위 대비"}));
            for (CompetitorFact c : f.competitors()) {
                String diff = c.previousRank1Bid() <= 0 ? "첫 기록"
                        : c.rank1Bid() == c.previousRank1Bid() ? "변동 없음"
                        : String.format("%+,d원", c.rank1Bid() - c.previousRank1Bid());
                comp.append("<tr>").append(td(c.keyword())).append(tdr(String.format("%,d", c.monthlySearches())))
                        .append(td(c.competition())).append(tdr(String.format("%,d", c.rank1Bid())))
                        .append(tdr(String.format("%,d", c.rank3Bid()))).append(tdr(String.format("%,d", c.rank5Bid())))
                        .append(td(diff)).append("</tr>");
            }
            comp.append("</table>");
        }
        TeamReport marketing = report(r, "마케팅팀");
        if (marketing != null) {
            List<String> cp = marketing.points().stream().filter(p -> p.contains("경쟁")).toList();
            if (!cp.isEmpty()) {
                comp.append("<ul style=\"margin:8px 0;padding-left:20px\">");
                cp.forEach(p -> comp.append("<li>").append(esc(p)).append("</li>"));
                comp.append("</ul>");
            }
        }
        h.append(section("4. 경쟁사 동향", comp.toString()));

        StringBuilder fin = new StringBuilder();
        teamBlock(fin, report(r, "자금관리팀"));
        h.append(section("자금관리팀 의견", fin.toString()));

        h.append("<p style=\"margin:24px 0 0;color:#9ca3af;font-size:12px\">마케팅 에이전트 팀이 자동으로 보낸 메일입니다. 지난 기록과 실행 내역: <a href=\"")
                .append(esc(publicUrl)).append("/agent-team\">").append(esc(publicUrl)).append("/agent-team</a></p>");
        h.append("</div></body></html>");
        return new Mail(subject, h.toString());
    }

    private static TeamReport report(RunResult r, String team) {
        return r.reports().stream().filter(t -> team.equals(t.team())).findFirst().orElse(null);
    }

    private static void teamBlock(StringBuilder b, TeamReport t) {
        if (t == null) {
            return;
        }
        b.append("<h3 style=\"font-size:15px;margin:12px 0 4px\">").append(esc(t.team())).append("</h3>");
        b.append("<p style=\"margin:0 0 4px\">").append(esc(t.summary())).append("</p>");
        if (!t.points().isEmpty()) {
            b.append("<ul style=\"margin:0;padding-left:20px\">");
            t.points().forEach(p -> b.append("<li>").append(esc(p)).append("</li>"));
            b.append("</ul>");
        }
    }

    private static void row(StringBuilder b, String label, Totals t) {
        b.append("<tr>").append(td(label)).append(tdr(String.format("%,d원", t.cost()))).append(tdr(String.format("%,d", t.imp())))
                .append(tdr(String.format("%,d", t.clk()))).append(tdr(t.clk() > 0 ? String.format("%,d원", t.cpc()) : "-"))
                .append(tdr(String.valueOf(t.leads()))).append(tdr(String.valueOf(t.conversions())))
                .append(tdr(t.results() > 0 ? String.format("%,d원", t.cpa()) : "-")).append("</tr>");
    }

    private static String section(String title, String body) {
        return "<h2 style=\"font-size:17px;margin:26px 0 8px;padding-bottom:6px;border-bottom:2px solid #111827\">" + esc(title) + "</h2>" + body;
    }

    private static String box(String title, String body) {
        return "<div style=\"border:1px solid #d1d5db;border-left:4px solid #2563eb;padding:12px 14px;margin:0 0 8px;background:#f9fafb\">"
                + "<div style=\"font-weight:700;margin-bottom:4px\">" + esc(title) + "</div>" + body + "</div>";
    }

    private static String table(String[] heads) {
        StringBuilder b = new StringBuilder("<table style=\"width:100%;border-collapse:collapse;font-size:13px;border-top:2px solid #111827\"><tr>");
        for (String head : heads) {
            b.append("<th style=\"").append(TH).append("\">").append(esc(head)).append("</th>");
        }
        return b.append("</tr>").toString();
    }

    private static String td(String v) {
        return "<td style=\"" + TD + "\">" + esc(v) + "</td>";
    }

    private static String tdr(String v) {
        return "<td style=\"" + TDR + "\">" + esc(v) + "</td>";
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
