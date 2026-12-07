-- 榜单快照：服务端每周从酷我拉一次，落库后所有客户端共用一份。
-- 不存音频，只存曲目信息，点播时由 SQMusic 现取直链。
CREATE TABLE IF NOT EXISTS rank_cache (
    bang       TEXT PRIMARY KEY,
    payload    JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
