-- 0010_lyric_cache.sql  本地曲目的「在线补词」缓存
--
-- 场景：曲库里很多本地文件没有同名 .lrc，也没有内嵌歌词。
-- 第一次请求 /api/v1/lyrics/{id} 时，服务端按「歌名 + 歌手」去在线音源搜一次，
-- 搜到的词就存在这张表里；此后再问同一首直接读库，不再打上游。
--
-- 存 JSONB 而不是写 .lrc 文件，两个原因：
--   1. 音乐目录常常是只读挂载（容器里 -v ro），写不进去；
--   2. 词是按 track_id 认的，跟文件放哪儿无关，重建索引也不丢。
--
-- source 记的是实际取到词的那个音源（kw/qq/kg…），排查问题时有用。

CREATE TABLE IF NOT EXISTS lyric_cache (
    track_id   BIGINT PRIMARY KEY,
    source     TEXT NOT NULL,
    payload    JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_lyric_cache_time ON lyric_cache (fetched_at);
