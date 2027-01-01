-- 비교 소개 글: 함께 비교할 상품들(JSON 배열 [{productName, linkUrl, productNotes, review, product}]). 비교가 아니면 NULL
ALTER TABLE affiliate_posts ADD COLUMN compare_json MEDIUMTEXT NULL;
