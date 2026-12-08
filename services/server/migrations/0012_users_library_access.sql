-- 0012_users_library_access.sql  本地曲库授权精确到账号
--
-- 以前「能不能看服务器上的音乐」是 settings 里一个全局开关，一开全开、
-- 一关全关，想给某个人开就只能把所有人都放开。现在改成每个用户一列：
-- 管理员在后台逐个点允许/不允许，互不影响。
--
-- 默认 false：新账号照旧只能在线听歌，要听本地曲库得管理员显式授权。

ALTER TABLE users ADD COLUMN IF NOT EXISTS library_access BOOLEAN NOT NULL DEFAULT false;

CREATE INDEX IF NOT EXISTS idx_users_library_access ON users (library_access);
