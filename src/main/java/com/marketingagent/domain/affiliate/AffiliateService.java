package com.marketingagent.domain.affiliate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.common.crypto.SecretCipher;
import com.marketingagent.common.exception.BadRequestException;
import com.marketingagent.common.exception.ResourceNotFoundException;
import com.marketingagent.common.security.CurrentUser;
import com.marketingagent.domain.affiliate.AffiliateDtos.CompareInput;
import com.marketingagent.domain.affiliate.AffiliateDtos.CompareItem;
import com.marketingagent.domain.affiliate.AffiliateDtos.PostRequest;
import com.marketingagent.domain.affiliate.AffiliateDtos.PostView;
import com.marketingagent.domain.affiliate.AffiliateDtos.SettingsRequest;
import com.marketingagent.domain.affiliate.AffiliateDtos.SettingsView;
import com.marketingagent.domain.affiliate.AffiliateDtos.Status;
import com.marketingagent.domain.affiliate.AffiliateWriter.Draft;
import com.marketingagent.domain.affiliate.NaverShopClient.Credentials;
import com.marketingagent.domain.affiliate.NaverShopClient.ShopItem;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 상품 1개 → 네이버 쇼핑 검색으로 실제 정보 확인 → AI 글 초안. AI 를 부르는 동안에는 DB 트랜잭션을 잡지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AffiliateService {

    static final int MAX_PHOTOS = 10;
    /** 대표 상품 말고 함께 비교할 수 있는 상품 수. */
    static final int MAX_COMPARE = 3;

    private final AffiliatePostRepository repository;
    private final NaverShopClient shopClient;
    private final AffiliateWriter writer;
    private final AffiliateProperties properties;
    private final ObjectMapper objectMapper;
    private final AffiliateSettingRepository settingRepository;
    private final SecretCipher cipher;

    public Status status() {
        Long companyId = CurrentUser.companyId();
        return new Status(credentials(companyId) != null, (int) usedToday(companyId), properties.maxPerDay());
    }

    public SettingsView settings() {
        return settingRepository.findByCompanyId(CurrentUser.companyId())
                .map(s -> new SettingsView(true, s.getNaverClientId(), s.getVerifiedAt()))
                .orElse(new SettingsView(false, null, null));
    }

    /** 키를 네이버에 실제로 확인한 뒤 저장한다. Secret 을 비우면 저장된 값을 그대로 쓴다. */
    public SettingsView saveSettings(SettingsRequest req) {
        Long companyId = CurrentUser.companyId();
        String id = trim(req.clientId());
        if (id == null) {
            throw new BadRequestException("Client ID 를 넣어 주세요.");
        }
        AffiliateSetting s = settingRepository.findByCompanyId(companyId).orElse(new AffiliateSetting(companyId));
        String secret = trim(req.clientSecret());
        if (secret == null) {
            if (s.getNaverClientSecretEnc() == null) {
                throw new BadRequestException("Client Secret 을 넣어 주세요.");
            }
            secret = cipher.decrypt(s.getNaverClientSecretEnc());
        }
        try {
            shopClient.verify(new Credentials(id, secret));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        s.change(cut(id, 100), cipher.encrypt(secret), CurrentUser.id());
        settingRepository.save(s);
        return settings();
    }

    public void deleteSettings() {
        settingRepository.findByCompanyId(CurrentUser.companyId()).ifPresent(settingRepository::delete);
    }

    /** 업체 키 → 없으면 서버 공용 키 → 없으면 null(사용자 설명만으로 씀). */
    Credentials credentials(Long companyId) {
        return settingRepository.findByCompanyId(companyId)
                .map(s -> {
                    try {
                        return new Credentials(s.getNaverClientId(), cipher.decrypt(s.getNaverClientSecretEnc()));
                    } catch (Exception e) {
                        log.warn("네이버 검색 키 복호화 실패 company={}", companyId);
                        return null;
                    }
                })
                .orElseGet(shopClient::serverDefault);
    }

    public List<PostView> list() {
        return repository.findTop100ByCompanyIdOrderByIdDesc(CurrentUser.companyId()).stream().map(this::view).toList();
    }

    public PostView get(Long id) {
        return view(require(id));
    }

    public PostView create(PostRequest req) {
        Long companyId = CurrentUser.companyId();
        if (usedToday(companyId) >= properties.maxPerDay()) {
            throw new BadRequestException("오늘 만들 수 있는 글 수(" + properties.maxPerDay() + "개)를 다 썼습니다. 내일 다시 해 주세요.");
        }
        AffiliatePost post = new AffiliatePost(companyId, CurrentUser.id());
        apply(post, req);
        return generate(repository.save(post));
    }

    /** 저장한 입력 그대로 다시 쓴다. 상품 정보도 다시 확인한다. */
    public PostView rewrite(Long id) {
        AffiliatePost post = require(id);
        post.retry();
        return generate(repository.save(post));
    }

    public void delete(Long id) {
        repository.delete(require(id));
    }

    private PostView generate(AffiliatePost post) {
        List<String> captions = captions(post);
        try {
            Credentials creds = credentials(post.getCompanyId());
            ShopItem item = shopClient.find(creds, post.getProductName(), post.getLinkUrl());
            post.product(item == null ? null : objectMapper.writeValueAsString(item));
            List<CompareItem> others = compareWith(post).stream()
                    .map(c -> new CompareItem(c.productName(), c.linkUrl(), c.productNotes(), c.review(),
                            shopClient.find(creds, c.productName(), c.linkUrl())))
                    .toList();
            Draft d;
            if (others.isEmpty()) {
                d = writer.write(post.getProductName(), item, post.getProductNotes(), post.getReview(), captions,
                        post.getKeyword());
            } else {
                post.compare(objectMapper.writeValueAsString(others));
                List<CompareItem> all = new ArrayList<>();
                all.add(new CompareItem(post.getProductName(), post.getLinkUrl(), post.getProductNotes(),
                        post.getReview(), item));
                all.addAll(others);
                d = writer.writeComparison(all, captions, post.getKeyword());
            }
            post.written(d.title(), objectMapper.writeValueAsString(d));
        } catch (Exception e) {
            log.warn("상품 글 생성 실패: {} {}", post.getProductName(), e.getMessage());
            post.failed("글을 만들지 못했습니다: " + e.getMessage());
        }
        return view(repository.save(post));
    }

    private void apply(AffiliatePost post, PostRequest req) {
        String name = trim(req.productName());
        if (name == null) {
            throw new BadRequestException("상품명을 넣어 주세요.");
        }
        String link = trim(req.linkUrl());
        if (link == null || !validLink(link)) {
            throw new BadRequestException("브랜드커넥트에서 받은 판매 링크(https://...)를 넣어 주세요.");
        }
        List<CompareItem> others = compareItems(name, req.compareWith());
        List<String> caps = req.photoCaptions() == null ? List.of() : req.photoCaptions();
        if (caps.size() > MAX_PHOTOS) {
            throw new BadRequestException("사진은 상품당 " + MAX_PHOTOS + "장까지 넣을 수 있습니다.");
        }
        List<String> clean = new ArrayList<>();
        caps.forEach(c -> clean.add(c == null ? "" : c.trim()));
        try {
            post.input(cut(name, 200), link, trim(req.productNotes()), trim(req.review()),
                    objectMapper.writeValueAsString(clean), cut(trim(req.keyword()), 100));
            post.compare(others.isEmpty() ? null : objectMapper.writeValueAsString(others));
        } catch (Exception e) {
            throw new BadRequestException("입력한 내용을 저장하지 못했습니다.");
        }
    }

    /** 비교할 상품 입력을 확인한다. 이름과 링크가 모두 빈 칸은 건너뛴다. */
    static List<CompareItem> compareItems(String mainName, List<CompareInput> in) {
        List<CompareItem> out = new ArrayList<>();
        List<String> names = new ArrayList<>(List.of(mainName));
        for (CompareInput c : in == null ? List.<CompareInput>of() : in) {
            String name = c == null ? null : trim(c.productName());
            String link = c == null ? null : trim(c.linkUrl());
            if (name == null && link == null) {
                continue;
            }
            if (name == null) {
                throw new BadRequestException("비교할 상품의 이름을 넣어 주세요.");
            }
            if (link != null && !validLink(link)) {
                throw new BadRequestException("비교할 상품의 판매 링크는 https:// 로 시작하는 주소로 넣어 주세요.");
            }
            if (names.contains(name)) {
                throw new BadRequestException("같은 상품이 두 번 들어 있습니다: " + name);
            }
            names.add(name);
            out.add(new CompareItem(cut(name, 200), link, trim(c.productNotes()), trim(c.review()), null));
        }
        if (out.size() > MAX_COMPARE) {
            throw new BadRequestException("한 글에서 비교할 상품은 모두 " + (MAX_COMPARE + 1) + "개까지 넣을 수 있습니다.");
        }
        return out;
    }

    static boolean validLink(String link) {
        if (link.length() > 1000) {
            return false;
        }
        try {
            URI u = URI.create(link);
            return ("https".equals(u.getScheme()) || "http".equals(u.getScheme())) && u.getHost() != null;
        } catch (Exception e) {
            return false;
        }
    }

    private long usedToday(Long companyId) {
        return repository.countByCompanyIdAndCreatedAtAfter(companyId, LocalDate.now().atStartOfDay());
    }

    private AffiliatePost require(Long id) {
        return repository.findByIdAndCompanyId(id, CurrentUser.companyId())
                .orElseThrow(() -> new ResourceNotFoundException("글을 찾을 수 없습니다."));
    }

    private List<String> captions(AffiliatePost p) {
        try {
            return p.getPhotoCaptions() == null ? List.of()
                    : objectMapper.readValue(p.getPhotoCaptions(), new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<CompareItem> compareWith(AffiliatePost p) {
        try {
            return p.getCompareJson() == null ? List.of()
                    : objectMapper.readValue(p.getCompareJson(), new TypeReference<List<CompareItem>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("저장해 둔 비교 상품을 읽지 못했습니다", e);
        }
    }

    private PostView view(AffiliatePost p) {
        ShopItem item = null;
        Draft draft = null;
        List<CompareItem> others = List.of();
        try {
            others = compareWith(p);
            if (p.getProductJson() != null) {
                item = objectMapper.readValue(p.getProductJson(), ShopItem.class);
            }
            if (p.getPostJson() != null) {
                draft = objectMapper.readValue(p.getPostJson(), Draft.class);
            }
        } catch (Exception e) {
            log.warn("상품 글 읽기 실패 id={} {}", p.getId(), e.getMessage());
        }
        return new PostView(p.getId(), p.getProductName(), p.getLinkUrl(), p.getKeyword(), p.getStatus(), p.getError(),
                item, others, draft, captions(p), AffiliateWriter.DISCLOSURE, p.getCreatedAt());
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.substring(0, Math.min(max, s.length()));
    }
}
