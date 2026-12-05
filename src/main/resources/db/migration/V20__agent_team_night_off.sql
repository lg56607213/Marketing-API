-- 에이전트 팀 새벽 차단: night_off 면 새벽에 캠페인을 끄고(night_paused 표시) 아침에 다시 켠다.
ALTER TABLE ad_campaigns ADD COLUMN night_off BIT NOT NULL DEFAULT 0;
ALTER TABLE ad_campaigns ADD COLUMN night_paused BIT NOT NULL DEFAULT 0;
