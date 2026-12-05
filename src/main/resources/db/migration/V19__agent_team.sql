-- 마케팅 에이전트 팀: 사이트 문의(전환) 수집과 팀 운영 기록.

-- 사이트 신청 폼이 보내는 문의. 개인정보(이름·전화번호)는 받지 않고 어느 광고·키워드에서 왔는지만 남긴다.
CREATE TABLE IF NOT EXISTS leads (
    id BIGINT NOT NULL AUTO_INCREMENT,
    ad_account_id BIGINT NOT NULL,
    ncc_campaign_id VARCHAR(50) NULL,
    source VARCHAR(40) NOT NULL,
    kind VARCHAR(40) NULL,
    keyword VARCHAR(100) NULL,
    ncc_keyword_id VARCHAR(50) NULL,
    media VARCHAR(60) NULL,
    search_query VARCHAR(100) NULL,
    device VARCHAR(10) NULL,
    landing_path VARCHAR(200) NULL,
    received_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_leads_account_received (ad_account_id, received_at),
    INDEX idx_leads_campaign_received (ad_account_id, ncc_campaign_id, received_at)
);

-- 어느 사이트의 문의를 어느 캠페인 성과로 볼지. 사이트가 보내는 source 값과 같아야 한다.
ALTER TABLE ad_campaigns ADD COLUMN lead_source VARCHAR(40) NULL;

-- 에이전트 팀이 한 번 돌 때마다 남기는 기록: 근거 수치, 팀별 보고, 총괄 결정, 실행 결과, 메일 발송 여부.
CREATE TABLE IF NOT EXISTS agent_team_runs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    ad_account_id BIGINT NOT NULL,
    ran_at DATETIME NOT NULL,
    run_trigger VARCHAR(20) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    actions_applied INT NOT NULL,
    mailed BIT NOT NULL,
    content_json LONGTEXT NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_agent_team_runs_account (ad_account_id, ran_at)
);
