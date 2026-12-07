-- 0009_guess_cache.sql  「猜你想听」快照
-- 每个人一份：payload 里是已经算好、已经按歌手交错排好的条目。
-- 计算要用到 SQMusic 搜索，不能每次进首页都跑一遍，所以一周一份，
-- 想立刻换就 refresh=1 强制重算。

CREATE TABLE IF NOT EXISTS guess_cache (
    user_id    TEXT PRIMARY KEY,
    payload    JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_guess_cache_time ON guess_cache (fetched_at);
