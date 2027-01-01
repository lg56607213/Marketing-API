package com.marketingagent.domain.affiliate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.ai.AiProvider;
import com.marketingagent.ai.AiRequest;
import com.marketingagent.domain.affiliate.AffiliateDtos.CompareItem;
import com.marketingagent.domain.affiliate.NaverShopClient.ShopItem;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 확인된 상품 정보와 사용자가 준 설명·후기만으로 네이버 블로그 글을 쓴다.
 * 광고 표시 문구와 판매 링크는 AI 에 맡기지 않고 코드가 넣는다(빠뜨리거나 바꾸지 않게).
 */
@Component
public class AffiliateWriter {

    /** 공정위 추천·보증 심사지침: 경제적 이해관계를 글 첫머리에 분명히 적는다. 네이버가 안내하는 문장 그대로 쓴다(바꾸지 말 것). */
    public static final String DISCLOSURE =
            "이 포스팅은 네이버 쇼핑 커넥트 활동의 일환으로, 판매 발생 시 수수료를 제공받습니다.";

    private static final String SYSTEM = """
            너는 네이버 블로그에 상품 소개 글을 쓰는 작가다. 읽는 사람이 살지 말지 판단하도록 돕는 정직한 글을 쓴다.
            절대 규칙:
            1. [확인된 상품 정보]와 [판매자 설명]에 있는 사실만 쓴다. 성분·스펙·효능·수치·혜택을 지어내지 않는다.
               모르는 내용은 "상세페이지에서 확인해 보세요"라고 쓴다.
            2. [내 후기]가 없으면 직접 써 본 것처럼 쓰지 않는다("써 보니", "직접 먹어 보니" 금지).
               이때는 "이런 분께 맞겠다", "고를 때 볼 점"처럼 정보·비교 중심으로 쓴다.
               [내 후기]가 있으면 그 내용만 1인칭 경험으로 살려 쓴다. 후기를 부풀리지 않는다.
            3. 의약품처럼 병을 고친다, 최고·1위·무조건 같은 단정·과장 표현을 쓰지 않는다.
            4. 가격은 "작성일 기준"이라고 붙이고, 바뀔 수 있다고 적는다.
            5. 광고 표시 문구와 구매 링크는 시스템이 따로 넣으니 본문에 쓰지 않는다.
            글 모양:
            - 제목: 검색 키워드를 앞쪽에 넣고 30자 안팎. 낚시성 제목 금지
            - 섹션 4~6개, 섹션마다 소제목 + 본문 2~4문단. 한 문단은 2~3문장. 모바일에서 읽기 쉽게 짧게
            - 전체 1,500~2,500자. 친근한 존댓말
            - 사진 자리: 섹션마다 photo 에 넣을 사진 번호를 하나 고르거나 null.
              쓸 수 있는 사진은 [사진 목록]에 있는 번호만. 같은 사진을 두 번 쓰지 않는다
            - tags: 네이버 블로그 태그 8~10개(# 없이)
            출력은 JSON 하나만:
            {"title":"","tags":[""],"sections":[{"heading":"","body":"","photo":"P1"}],"summary":"한 줄 요약"}
            body 의 문단 구분은 빈 줄로 한다.
            """;

    private static final String COMPARE_SYSTEM = """
            너는 네이버 블로그에 상품 비교 글을 쓰는 구매 분석가다. 읽는 사람이 자기 상황에 맞는 상품을 고르도록 돕는다.
            절대 규칙:
            1. 상품마다 주어진 [확인된 정보]·[판매자 설명]·[내 후기]에 있는 사실만 쓴다. 성분·스펙·효능·수치를 지어내지 않는다.
               한 상품에만 있는 정보로 다른 상품이 못하다고 쓰지 않는다. 모르는 항목은 "확인 안 됨"이라고 쓴다.
            2. [내 후기]가 있는 상품만 써 본 것처럼 쓴다. 후기가 없는 상품은 체험담 금지("써 보니" 등).
               후기가 일부 상품에만 있으면 어떤 상품을 써 봤고 어떤 상품은 정보만 비교했는지 본문에 밝힌다.
            3. 최고·1위·무조건 같은 단정이나 근거 없는 순위, 다른 상품을 깎아내리는 표현을 쓰지 않는다.
               모든 상품에 장점과 아쉬운 점(또는 확인이 필요한 점)을 같은 기준으로 적는다.
            4. 가격은 "작성일 기준"이라고 붙이고, 바뀔 수 있다고 적는다.
            5. 광고 표시 문구와 구매 링크는 시스템이 따로 넣으니 본문에 쓰지 않는다.
            글 모양:
            - 제목: 검색 키워드를 앞쪽에 넣고 30자 안팎. 낚시성 제목 금지
            - 첫 섹션에서 어떤 상황이면 어떤 상품이 맞는지 결론부터 쓴다
            - 상품마다 섹션을 하나 이상 두고 item 에 상품 번호(A, B..)를 넣는다. 공통 섹션은 item 을 null 로 한다
            - 고를 때 볼 기준, 구매 전 확인할 점을 넣되 소제목과 순서는 상품과 키워드에 맞게 매번 다르게 짠다
            - 전체 1,800~3,000자. 한 문단은 2~3문장. 친근한 존댓말
            - table: 비교표 3~6줄. values 는 상품 번호 순서대로 상품 수만큼. 모르는 칸은 "확인 안 됨".
              가격·브랜드 줄은 시스템이 넣으니 쓰지 않는다
            - 사진: 섹션마다 photo 에 [사진 목록]의 번호를 하나 고르거나 null. 그 상품의 사진만 쓰고 두 번 쓰지 않는다
            - tags: 네이버 블로그 태그 8~10개(# 없이)
            출력은 JSON 하나만:
            {"title":"","tags":[""],"table":[{"label":"용량","values":["",""]}],
             "sections":[{"heading":"","body":"","photo":"P1","item":"A"}],"summary":"한 줄 요약"}
            body 의 문단 구분은 빈 줄로 한다.
            """;

    static final String UNKNOWN = "확인 안 됨";

    private final AiProvider aiProvider;
    private final AffiliateProperties properties;
    private final ObjectMapper objectMapper;

    public AffiliateWriter(AiProvider aiProvider, AffiliateProperties properties, ObjectMapper objectMapper) {
        this.aiProvider = aiProvider;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /** @param item 비교 글에서 이 섹션이 다루는 상품 번호(A, B..). 공통 섹션이거나 비교 글이 아니면 null */
    public record Section(String heading, String body, String photo, String item) {}

    /** 비교표 한 줄. values 는 상품 순서(A, B..)대로 상품 수만큼 있다. */
    public record TableRow(String label, List<String> values) {}

    /** @param table 비교 글의 비교표. 비교 글이 아니면 null */
    public record Draft(String title, List<String> tags, List<Section> sections, String summary,
                        List<TableRow> table) {}

    /**
     * @param photos 사진 번호 → 설명. P1 은 상품 대표 사진, M1.. 은 사용자가 올린 사진
     */
    public Draft write(String productName, ShopItem item, String notes, String review, List<String> myPhotoCaptions,
                       String keyword) throws Exception {
        String user = userPrompt(productName, item, notes, review, myPhotoCaptions, keyword, LocalDate.now());
        String raw = aiProvider.generate(new AiRequest(SYSTEM, user, properties.writeModel())).content();
        return parse(objectMapper, raw, allowedPhotos(item, myPhotoCaptions));
    }

    /** @param items 첫 번째가 대표 상품(A), 이어서 B, C.. 사진은 P1 = A 의 대표 사진, P2 = B .. */
    public Draft writeComparison(List<CompareItem> items, List<String> myPhotoCaptions, String keyword) throws Exception {
        String user = comparePrompt(items, myPhotoCaptions, keyword, LocalDate.now());
        String raw = aiProvider.generate(new AiRequest(COMPARE_SYSTEM, user, properties.writeModel())).content();
        return parseComparison(objectMapper, raw, items, myPhotoCaptions);
    }

    static String comparePrompt(List<CompareItem> items, List<String> captions, String keyword, LocalDate today) {
        StringBuilder sb = new StringBuilder();
        sb.append("[검색 키워드] ").append(blank(keyword) ? items.get(0).productName() + " 비교" : keyword).append('\n');
        sb.append("[작성일] ").append(today).append('\n');
        for (int i = 0; i < items.size(); i++) {
            CompareItem c = items.get(i);
            sb.append("\n===== 상품 ").append(code(i)).append(": ").append(c.productName()).append(" =====\n");
            sb.append("[확인된 정보 · 네이버 쇼핑]\n");
            shopLines(sb, c.product());
            sb.append("[판매자 설명]\n").append(blank(c.productNotes()) ? "(없음)" : cut(c.productNotes(), 5000));
            sb.append("\n[내 후기]\n").append(blank(c.review()) ? "(없음 — 체험담 금지)" : cut(c.review(), 3000)).append('\n');
        }
        sb.append("\n[사진 목록]\n");
        for (int i = 0; i < items.size(); i++) {
            if (hasImage(items.get(i).product())) {
                sb.append("P").append(i + 1).append(": 상품 ").append(code(i)).append(" 대표 사진\n");
            }
        }
        appendMyPhotos(sb, captions);
        if (comparePhotos(items, captions).isEmpty()) {
            sb.append("(없음 — photo 는 모두 null)\n");
        }
        return sb.toString();
    }

    static List<String> comparePhotos(List<CompareItem> items, List<String> captions) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (hasImage(items.get(i).product())) {
                ids.add("P" + (i + 1));
            }
        }
        for (int i = 0; i < captions.size(); i++) {
            ids.add("M" + (i + 1));
        }
        return ids;
    }

    static Draft parseComparison(ObjectMapper om, String raw, List<CompareItem> items, List<String> captions)
            throws Exception {
        JsonNode n = json(om, raw);
        List<String> unused = new ArrayList<>(comparePhotos(items, captions));
        List<Section> sections = new ArrayList<>();
        for (JsonNode x : n.path("sections")) {
            String body = x.path("body").asText("").trim();
            if (body.isEmpty()) {
                continue;
            }
            String item = x.path("item").isTextual() ? x.path("item").asText().trim().toUpperCase() : null;
            int index = item == null || item.length() != 1 ? -1 : item.charAt(0) - 'A';
            if (index < 0 || index >= items.size()) {
                item = null;
            }
            String photo = x.path("photo").isTextual() ? x.path("photo").asText().trim().toUpperCase() : null;
            // 상품 대표 사진이 다른 상품의 설명에 붙으면 잘못된 정보가 되므로 지운다
            boolean wrongItem = photo != null && photo.startsWith("P") && item != null && !photo.equals("P" + (index + 1));
            if (photo != null && (wrongItem || !unused.remove(photo))) {
                photo = null;
            }
            sections.add(new Section(x.path("heading").asText("").trim(), body, photo, item));
        }
        if (sections.isEmpty()) {
            throw new IllegalStateException("AI 가 본문을 쓰지 않았습니다");
        }
        for (int i = 0; i < items.size(); i++) {
            String code = code(i);
            if (sections.stream().noneMatch(s -> code.equals(s.item()))) {
                throw new IllegalStateException("AI 가 상품 " + code + "(" + items.get(i).productName() + ") 설명을 빠뜨렸습니다");
            }
        }
        // 쓰지 않은 상품 대표 사진은 그 상품의 빈 섹션에만 채운다
        for (int i = 0; i < sections.size(); i++) {
            Section s = sections.get(i);
            if (s.photo() == null && s.item() != null) {
                String p = "P" + (s.item().charAt(0) - 'A' + 1);
                if (unused.remove(p)) {
                    sections.set(i, new Section(s.heading(), s.body(), p, s.item()));
                }
            }
        }
        return new Draft(title(n), tags(n), sections, n.path("summary").asText("").trim(), table(n, items));
    }

    /** 가격·브랜드는 확인된 값으로 코드가 넣고, 나머지 줄은 칸 수를 상품 수에 맞춘다. */
    private static List<TableRow> table(JsonNode n, List<CompareItem> items) {
        List<TableRow> rows = new ArrayList<>();
        rows.add(new TableRow("네이버 쇼핑 가격(작성일 기준)", items.stream()
                .map(c -> c.product() == null || c.product().lowPrice() == null ? UNKNOWN : won(c.product().lowPrice()))
                .toList()));
        rows.add(new TableRow("브랜드", items.stream()
                .map(c -> c.product() == null || blank(c.product().brand()) ? UNKNOWN : c.product().brand()).toList()));
        for (JsonNode r : n.path("table")) {
            String label = r.path("label").asText("").trim();
            if (label.isEmpty() || label.contains("가격") || label.contains("브랜드") || rows.size() >= 8) {
                continue;
            }
            List<String> values = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                String v = r.path("values").path(i).asText("").trim();
                values.add(v.isEmpty() ? UNKNOWN : v);
            }
            if (values.stream().anyMatch(v -> !UNKNOWN.equals(v))) {
                rows.add(new TableRow(label, values));
            }
        }
        rows.removeIf(r -> r.values().stream().allMatch(UNKNOWN::equals));
        return rows;
    }

    static String code(int index) {
        return String.valueOf((char) ('A' + index));
    }

    private static boolean hasImage(ShopItem item) {
        return item != null && item.image() != null;
    }

    private static String won(Long price) {
        return NumberFormat.getInstance(Locale.KOREA).format(price) + "원";
    }

    static String userPrompt(String productName, ShopItem item, String notes, String review, List<String> captions,
                             String keyword, LocalDate today) {
        StringBuilder sb = new StringBuilder();
        sb.append("[상품명] ").append(productName).append('\n');
        sb.append("[검색 키워드] ").append(blank(keyword) ? productName : keyword).append('\n');
        sb.append("[작성일] ").append(today).append("\n\n[확인된 상품 정보 · 네이버 쇼핑]\n");
        shopLines(sb, item);
        sb.append("\n[판매자 설명 · 상세페이지에서 옮긴 내용]\n").append(blank(notes) ? "(없음)" : cut(notes, 8000));
        sb.append("\n\n[내 후기]\n").append(blank(review) ? "(없음 — 체험담 금지)" : cut(review, 4000));
        sb.append("\n\n[사진 목록]\n");
        if (item != null && item.image() != null) {
            sb.append("P1: 상품 대표 사진\n");
        }
        appendMyPhotos(sb, captions);
        if ((item == null || item.image() == null) && captions.isEmpty()) {
            sb.append("(없음 — photo 는 모두 null)\n");
        }
        return sb.toString();
    }

    private static void shopLines(StringBuilder sb, ShopItem item) {
        if (item == null) {
            sb.append("(확인하지 못함. 아래 판매자 설명만 사실로 쓴다)\n");
            return;
        }
        line(sb, "상품명", item.title());
        line(sb, "최저가", item.lowPrice() == null ? null : won(item.lowPrice()) + " (작성일 기준)");
        line(sb, "판매처", item.mallName());
        line(sb, "브랜드", item.brand());
        line(sb, "제조사", item.maker());
        line(sb, "분류", item.category());
    }

    private static void appendMyPhotos(StringBuilder sb, List<String> captions) {
        for (int i = 0; i < captions.size(); i++) {
            sb.append("M").append(i + 1).append(": 내가 찍은 사진 — ")
                    .append(blank(captions.get(i)) ? "설명 없음" : captions.get(i)).append('\n');
        }
    }

    static List<String> allowedPhotos(ShopItem item, List<String> captions) {
        List<String> ids = new ArrayList<>();
        if (item != null && item.image() != null) {
            ids.add("P1");
        }
        for (int i = 0; i < captions.size(); i++) {
            ids.add("M" + (i + 1));
        }
        return ids;
    }

    /** AI 가 없는 사진 번호를 쓰거나 같은 사진을 두 번 쓰면 지운다. 안 쓴 사진은 빈 섹션 자리에 채운다. */
    static Draft parse(ObjectMapper om, String raw, List<String> allowed) throws Exception {
        JsonNode n = json(om, raw);
        String title = title(n);
        List<String> tags = tags(n);
        List<String> unused = new ArrayList<>(allowed);
        List<Section> sections = new ArrayList<>();
        for (JsonNode x : n.path("sections")) {
            String photo = x.path("photo").isTextual() ? x.path("photo").asText().trim().toUpperCase() : null;
            if (photo != null && !unused.remove(photo)) {
                photo = null;
            }
            String body = x.path("body").asText("").trim();
            if (!body.isEmpty()) {
                sections.add(new Section(x.path("heading").asText("").trim(), body, photo, null));
            }
        }
        if (sections.isEmpty()) {
            throw new IllegalStateException("AI 가 본문을 쓰지 않았습니다");
        }
        for (int i = 0; i < sections.size() && !unused.isEmpty(); i++) {
            Section sec = sections.get(i);
            if (sec.photo() == null) {
                sections.set(i, new Section(sec.heading(), sec.body(), unused.remove(0), null));
            }
        }
        return new Draft(title, tags, sections, n.path("summary").asText("").trim(), null);
    }

    private static JsonNode json(ObjectMapper om, String raw) throws Exception {
        int s = raw.indexOf('{');
        int e = raw.lastIndexOf('}');
        if (s < 0 || e <= s) {
            throw new IllegalStateException("AI 응답에 JSON 이 없습니다");
        }
        return om.readTree(raw.substring(s, e + 1));
    }

    private static String title(JsonNode n) {
        String title = n.path("title").asText("").trim();
        if (title.isEmpty()) {
            throw new IllegalStateException("AI 가 제목을 쓰지 않았습니다");
        }
        return title;
    }

    private static List<String> tags(JsonNode n) {
        List<String> tags = new ArrayList<>();
        n.path("tags").forEach(t -> {
            String v = t.asText("").replace("#", "").trim();
            if (!v.isEmpty() && !tags.contains(v) && tags.size() < 10) {
                tags.add(v);
            }
        });
        return tags;
    }

    private static void line(StringBuilder sb, String k, String v) {
        if (!blank(v)) {
            sb.append(k).append(": ").append(v).append('\n');
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String cut(String s, int max) {
        return s.substring(0, Math.min(max, s.length()));
    }
}
