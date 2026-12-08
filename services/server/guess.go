package main

import (
	"context"
	"encoding/json"
	"log"
	"net/http"
	"os"
	"sort"
	"strings"
	"sync"
	"time"
)

// 「猜你想听」：从「我常听什么」出发，去两个地方找歌。
//
// 上游 SQMusic 没有个性推荐接口（那要账号 cookie），所以自己搭一套：
//   - 数据源一：本地曲库里常听 / 收藏的歌手（play_history + favorites）
//   - 数据源二：在线听过 / 收藏的歌手（online_history + online_favorites）
// 两边合成一份歌手权重，再按歌手各取两路候选：
//   - 本地曲库里这个歌手、但很久没点过的歌（能秒播，也帮用户想起自己有什么）
//   - SQMusic 搜这个歌手的新歌（发现新的，走在线播放）
// 最后按歌手权重轮流出牌，本地和在线交错，避免一整段全是同一种来源。
//
// 计算要用 SQMusic 搜索，不可能每次进首页都跑一遍：一人一份快照，
// 一周内直接读缓存，refresh=1 才重算——和榜单同一套节奏。

// guessTTL 一份推荐的有效期。用户要的是「每周拉一次」。
const guessTTL = 7 * 24 * time.Hour

// guessBuildCount 一次算多少条。客户端默认只要 40，多算一些，
// 换 limit 时不必重算，也够「换一批」抖动时挑。
const guessBuildCount = 60

// maxGuessArtists 最多拿几个歌手去搜。每个歌手一次 SQMusic 请求，
// 再多就不是「猜你想听」而是「把曲库翻一遍」了。
const maxGuessArtists = 8

// GuessSong 是推荐里的一条。本地与在线共用一套字段，客户端只按 kind 分支：
// localId > 0 是曲库里的歌，否则用 source + songId 走在线播放。
type GuessSong struct {
	Kind   string `json:"kind"` // local | online
	Title  string `json:"title"`
	Artist string `json:"artist"`
	Album  string `json:"album,omitempty"`
	// Reason 直接展示给用户看：「因为你常听 周杰伦」。
	// 推荐不给理由，用户只会觉得是随机塞的。
	Reason     string `json:"reason"`
	Seed       string `json:"seed,omitempty"`
	DurationMs int    `json:"durationMs,omitempty"`

	LocalID  int64  `json:"localId,omitempty"`
	Format   string `json:"format,omitempty"`
	HasCover bool   `json:"hasCover,omitempty"`

	Source   string `json:"source,omitempty"`
	SongID   string `json:"songId,omitempty"`
	Quality  string `json:"quality,omitempty"`
	CoverURL string `json:"cover,omitempty"`
}

// GuessArtist 是画像里权重最高的一批歌手，界面上用来解释「为什么推这些」。
type GuessArtist struct {
	Name   string  `json:"name"`
	Weight float64 `json:"weight"`
}

// guessSnapshot 是一个人的推荐快照，也是落库的单位。
type guessSnapshot struct {
	Items       []GuessSong   `json:"items"`
	Artists     []GuessArtist `json:"artists"`
	LocalPlays  int           `json:"localPlays"`
	OnlinePlays int           `json:"onlinePlays"`
	Favorites   int           `json:"favorites"`
	FetchedAt   time.Time     `json:"fetchedAt"`
}

// ---------------------------------------------------------------- 接口

func (a *App) handleGuess(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	limit := clampLimit(atoiOr(q.Get("limit"), 0), 40, 100)
	force := q.Get("refresh") == "1"

	libOK := a.canReadLibrary(r)
	snap, warn, err := a.guessSnapshot(r.Context(), nameOf(r), limit, force, libOK)
	if err != nil {
		writeErr(w, 502, "guess_unavailable", err.Error())
		return
	}

	// 拷贝一份再改：snap 和缓存共用底层数组，直接截断会改坏快照
	items := append([]GuessSong(nil), snap.Items...)
	if !libOK {
		// 快照可能是在开关打开时算的（里面带本地歌），这里再兜一刀：
		// 权限是现算的，缓存不能把旧权限带出去。
		kept := items[:0]
		for _, it := range items {
			if it.Kind != "local" {
				kept = append(kept, it)
			}
		}
		items = kept
	}
	if len(items) > limit {
		items = items[:limit]
	}
	// 有些在线推荐其实曲库里早就下载过，标成 local 让客户端直接播本地那份，
	// 省一次回源，也避免同一首歌在「已下载」和「在线」之间反复横跳。
	// 普通用户看不到本地库，这一步要整段跳过，否则会把推荐项又变回 local。
	if libOK {
		probe := make([]OnlineSong, 0, len(items))
		idx := make([]int, 0, len(items))
		for i, it := range items {
			if it.Kind == "online" {
				probe = append(probe, OnlineSong{Title: it.Title, Artist: it.Artist})
				idx = append(idx, i)
			}
		}
		a.markOwned(r.Context(), probe)
		locals := make([]int64, 0, len(idx))
		for j, i := range idx {
			if probe[j].Owned && probe[j].LocalID > 0 {
				items[i].Kind = "local"
				items[i].LocalID = probe[j].LocalID
				items[i].Format = ""
				items[i].HasCover = false
				items[i].Source = ""
				items[i].SongID = ""
				items[i].Quality = ""
				items[i].CoverURL = ""
				locals = append(locals, probe[j].LocalID)
			}
		}
		// 换成本地条目后要补回文件信息，否则前端显示不出格式、
		// 也会因为 hasCover=false 而以为没有封面。
		for id, brief := range a.trackBriefs(r.Context(), locals) {
			for i := range items {
				if items[i].Kind == "local" && items[i].LocalID == id {
					items[i].Format = brief.format
					items[i].HasCover = brief.hasCover
				}
			}
		}
	}

	payload := map[string]any{
		"items":     items,
		"artists":   snap.Artists,
		"total":     len(snap.Items),
		"updatedAt": snap.FetchedAt.Format(time.RFC3339),
		"nextAt":    snap.FetchedAt.Add(guessTTL).Format(time.RFC3339),
		"refreshed": force,
		"basedOn": map[string]int{
			"localPlays":  snap.LocalPlays,
			"onlinePlays": snap.OnlinePlays,
			"favorites":   snap.Favorites,
		},
	}
	if !force && time.Now().After(snap.FetchedAt.Add(guessTTL)) {
		payload["stale"] = true
	}
	if warn != "" {
		payload["warning"] = warn
	}
	if len(items) == 0 {
		payload["note"] = "先听几首歌，或者收藏几首，这里就会按你的口味推荐"
	}
	writeJSON(w, 200, payload)
}

// handleReportOnlinePlay 记录一次在线起播。
//
// 在线歌没有曲库 id，/history/{id} 收不了；而「猜你想听」必须知道
// 用户在线听了什么，否则永远只按本地曲库推。
func (a *App) handleReportOnlinePlay(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Source     string `json:"source"`
		SongID     string `json:"songId"`
		Title      string `json:"title"`
		Artist     string `json:"artist"`
		Album      string `json:"album"`
		Cover      string `json:"cover"`
		DurationMs int    `json:"durationMs"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	in.Source = strings.TrimSpace(in.Source)
	in.SongID = strings.TrimSpace(in.SongID)
	if in.Source == "" || in.SongID == "" {
		writeErr(w, 400, "bad_request", "source 与 songId 必填")
		return
	}

	// 30 秒内同一首重复上报忽略：暂停再播、拖动进度都会连续触发。
	res, err := a.db.ExecContext(r.Context(), `
		INSERT INTO online_history
			(user_id, source, song_id, title, artist, album, cover, duration_ms)
		SELECT $1, $2, $3, $4, $5, $6, $7, $8
		WHERE NOT EXISTS (
			SELECT 1 FROM online_history
			WHERE user_id = $1 AND source = $2 AND song_id = $3
			  AND played_at > now() - interval '30 seconds'
		)`,
		nameOf(r), in.Source, in.SongID, in.Title, in.Artist, in.Album, in.Cover, in.DurationMs)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	n, _ := res.RowsAffected()
	writeJSON(w, 202, map[string]any{"recorded": n > 0})
}

// ---------------------------------------------------------------- 取快照

// guessMutex 让同一用户的构建串行：首页请求和后台预热撞在一起时，
// 只让一个人去搜，另一个等结果，避免对 SQMusic 打两遍。
var guessMutex sync.Map // user -> *sync.Mutex

func guessLock(user string) *sync.Mutex {
	v, _ := guessMutex.LoadOrStore(user, &sync.Mutex{})
	return v.(*sync.Mutex)
}

func (a *App) guessSnapshot(ctx context.Context, user string, limit int, force bool, libraryOK bool) (guessSnapshot, string, error) {
	cached, hasCache := a.loadGuess(ctx, user)
	if !force && hasCache && time.Since(cached.FetchedAt) < guessTTL {
		return cached, "", nil
	}

	mu := guessLock(user)
	mu.Lock()
	defer mu.Unlock()

	// 排队等锁的时候，别人可能已经算好并写库了，再看一眼，别白搜一遍。
	// 但窗口只有 15 秒：这只防「连点刷新」，用户真想要新的，等一下就重算。
	if c2, ok := a.loadGuess(ctx, user); ok && time.Since(c2.FetchedAt) < 15*time.Second {
		return c2, "", nil
	}

	// 构建可能被用户离开页面取消，也可能要串几次搜索：给它自己的时限。
	bctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
	defer cancel()

	n := guessBuildCount
	if limit > n {
		n = limit
	}
	fresh, err := a.buildGuess(bctx, user, n, libraryOK)
	if err != nil {
		if hasCache {
			log.Printf("guess %s 重算失败，继续用旧的: %v", user, err)
			return cached, "这次没算成功，先看上次的结果：" + err.Error(), nil
		}
		return guessSnapshot{}, "", err
	}
	fresh.FetchedAt = time.Now()
	a.saveGuess(context.WithoutCancel(ctx), user, fresh)
	return fresh, "", nil
}

func (a *App) loadGuess(ctx context.Context, user string) (guessSnapshot, bool) {
	var raw []byte
	var at time.Time
	if err := a.db.QueryRowContext(ctx,
		`SELECT payload, fetched_at FROM guess_cache WHERE user_id = $1`, user).Scan(&raw, &at); err != nil {
		return guessSnapshot{}, false
	}
	var s guessSnapshot
	if json.Unmarshal(raw, &s) != nil {
		return guessSnapshot{}, false
	}
	s.FetchedAt = at
	return s, true
}

func (a *App) saveGuess(ctx context.Context, user string, s guessSnapshot) {
	if a.db == nil || len(s.Items) == 0 {
		return
	}
	raw, err := json.Marshal(s)
	if err != nil {
		return
	}
	if _, err := a.db.ExecContext(ctx, `
		INSERT INTO guess_cache (user_id, payload, fetched_at) VALUES ($1, $2, $3)
		ON CONFLICT (user_id) DO UPDATE SET payload = $2, fetched_at = $3`,
		user, raw, s.FetchedAt); err != nil {
		log.Printf("save guess %s: %v", user, err)
	}
}

// guessScheduler 每周把过期的推荐补一遍。
//
// 不预热的话，第一个打开 App 的人要等 SQMusic 搜完才有内容；
// 预热以后首页永远是秒开，只是数据可能旧一两天。
func (a *App) guessScheduler(ctx context.Context) {
	select {
	case <-ctx.Done():
		return
	case <-time.After(90 * time.Second):
	}
	a.refreshDueGuess(ctx)

	t := time.NewTicker(30 * time.Minute)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			a.refreshDueGuess(ctx)
		}
	}
}

func (a *App) refreshDueGuess(ctx context.Context) {
	// 近 30 天有活动的人才值得算：长期不用的账号，每次开机都去搜一遍纯浪费。
	rows, err := a.db.QueryContext(ctx, `
		SELECT u.user_id FROM (
			SELECT DISTINCT user_id FROM play_history WHERE played_at > now() - interval '30 days'
			UNION
			SELECT DISTINCT user_id FROM online_history WHERE played_at > now() - interval '30 days'
		) u
		LEFT JOIN guess_cache g ON g.user_id = u.user_id
		WHERE g.user_id IS NULL OR g.fetched_at < now() - interval '7 days'
		LIMIT 20`)
	if err != nil {
		return
	}
	users := make([]string, 0, 20)
	for rows.Next() {
		var u string
		if rows.Scan(&u) == nil && u != "" {
			users = append(users, u)
		}
	}
	rows.Close()

	for _, u := range users {
		if ctx.Err() != nil {
			return
		}
		bctx, cancel := context.WithTimeout(ctx, 60*time.Second)
		// 预热时按这个用户真实权限算，避免把本地歌写进普通用户的快照
		role := ""
		_ = a.db.QueryRowContext(ctx, `SELECT role FROM users WHERE username = $1`, u).Scan(&role)
		libOK := role == "admin" || a.userLibraryAllowed(ctx, u)
		s, err := a.buildGuess(bctx, u, guessBuildCount, libOK)
		cancel()
		if err != nil {
			log.Printf("guess %s 预热失败: %v", u, err)
			continue
		}
		s.FetchedAt = time.Now()
		a.saveGuess(context.WithoutCancel(ctx), u, s)
		log.Printf("guess %s 已更新: %d 首", u, len(s.Items))
	}
}

// ---------------------------------------------------------------- 画像

// tasteArtist 是加权后的一个歌手，local/online 记的是两个数据源各自贡献了多少。
type tasteArtist struct {
	Name   string
	Weight float64
	Local  int
	Online int
}

type taste struct {
	artists     []tasteArtist
	heardLocal  map[int64]bool
	heardOnline map[string]bool
	localPlays  int
	onlinePlays int
	favorites   int
}

// loadTaste 把两个数据源读成一份口味画像。
//
// 权重：收藏 2、播放 1，都只看最近 90 天（口味会漂）。
// 在线歌的 artist 常是「甲 / 乙」，统一拆开累加，否则和本地「甲」对不上。
func (a *App) loadTaste(ctx context.Context, user string) (taste, error) {
	t := taste{
		artists:     []tasteArtist{},
		heardLocal:  map[int64]bool{},
		heardOnline: map[string]bool{},
	}

	type acc struct {
		name   string
		weight float64
		local  int
		online int
	}
	bucket := map[string]*acc{}

	add := func(display string, w float64, local, online int) {
		key := strings.ToLower(strings.TrimSpace(display))
		if key == "" {
			return
		}
		b := bucket[key]
		if b == nil {
			b = &acc{name: strings.TrimSpace(display)}
			bucket[key] = b
		}
		b.weight += w
		b.local += local
		b.online += online
	}

	// 本地：收藏 2、历史 1
	localRows, err := a.db.QueryContext(ctx, `
		SELECT t.artist, 2.0::float8 FROM favorites f JOIN tracks t ON t.id = f.track_id
		WHERE f.user_id = $1 AND trim(t.artist) <> ''
		UNION ALL
		SELECT t.artist, 1.0::float8 FROM play_history h JOIN tracks t ON t.id = h.track_id
		WHERE h.user_id = $1 AND trim(t.artist) <> ''
		  AND h.played_at > now() - interval '90 days'`, user)
	if err != nil {
		return t, err
	}
	for localRows.Next() {
		var artist string
		var w float64
		if err := localRows.Scan(&artist, &w); err != nil {
			localRows.Close()
			return t, err
		}
		for _, one := range splitArtists(artist) {
			add(one, w, 1, 0)
		}
	}
	localRows.Close()

	// 在线：在线收藏 2、在线历史 1
	onlineRows, err := a.db.QueryContext(ctx, `
		SELECT artist, 2.0::float8 FROM online_favorites
		WHERE user_id = $1 AND trim(artist) <> ''
		UNION ALL
		SELECT artist, 1.0::float8 FROM online_history
		WHERE user_id = $1 AND trim(artist) <> ''
		  AND played_at > now() - interval '90 days'`, user)
	if err != nil {
		return t, err
	}
	for onlineRows.Next() {
		var artist string
		var w float64
		if err := onlineRows.Scan(&artist, &w); err != nil {
			onlineRows.Close()
			return t, err
		}
		for _, one := range splitArtists(artist) {
			add(one, w, 0, 1)
		}
	}
	onlineRows.Close()

	list := make([]tasteArtist, 0, len(bucket))
	for _, b := range bucket {
		list = append(list, tasteArtist{Name: b.name, Weight: b.weight, Local: b.local, Online: b.online})
	}
	sort.SliceStable(list, func(i, j int) bool {
		if list[i].Weight != list[j].Weight {
			return list[i].Weight > list[j].Weight
		}
		// 同权重时本地歌手优先：本地有歌，推荐能立刻播
		return list[i].Local > list[j].Local
	})
	t.artists = list

	// 近 30 天点过的本地歌不再推——推了用户也会跳过
	rows, err := a.db.QueryContext(ctx, `
		SELECT DISTINCT track_id FROM play_history
		WHERE user_id = $1 AND played_at > now() - interval '30 days'`, user)
	if err != nil {
		return t, err
	}
	for rows.Next() {
		var id int64
		if rows.Scan(&id) == nil {
			t.heardLocal[id] = true
		}
	}
	rows.Close()

	// 在线听过的按「歌名+首歌手」记，比 id 稳：同一个 id 可能换音源就变了。
	//
	// 这里同时把「本地近 30 天听过的歌」按歌名记进来：不然会出怪事——
	// 用户在曲库里把《夜曲》循环了五遍，本地候选已经被 id 排除了，
	// 在线搜索却又把同一首歌捞回来，看起来像推荐系统失忆。
	hrows, err := a.db.QueryContext(ctx, `
		SELECT title, artist FROM online_history
		WHERE user_id = $1 AND played_at > now() - interval '180 days'
		UNION ALL
		SELECT title, artist FROM online_favorites WHERE user_id = $1
		UNION ALL
		SELECT t.title, t.artist FROM play_history h JOIN tracks t ON t.id = h.track_id
		WHERE h.user_id = $1 AND h.played_at > now() - interval '30 days'`, user)
	if err != nil {
		return t, err
	}
	for hrows.Next() {
		var title, artist string
		if hrows.Scan(&title, &artist) == nil {
			t.heardOnline[guessKey(title, artist)] = true
		}
	}
	hrows.Close()

	if err := a.db.QueryRowContext(ctx, `
		SELECT count(*)::int FROM play_history
		WHERE user_id = $1 AND played_at > now() - interval '90 days'`, user).Scan(&t.localPlays); err != nil {
		return t, err
	}
	if err := a.db.QueryRowContext(ctx, `
		SELECT count(*)::int FROM online_history
		WHERE user_id = $1 AND played_at > now() - interval '90 days'`, user).Scan(&t.onlinePlays); err != nil {
		return t, err
	}
	if err := a.db.QueryRowContext(ctx, `
		SELECT (SELECT count(*) FROM favorites WHERE user_id = $1)
		     + (SELECT count(*) FROM online_favorites WHERE user_id = $1)`, user).Scan(&t.favorites); err != nil {
		return t, err
	}
	return t, nil
}

// ---------------------------------------------------------------- 生成

func (a *App) buildGuess(ctx context.Context, user string, limit int, libraryOK bool) (guessSnapshot, error) {
	t, err := a.loadTaste(ctx, user)
	if err != nil {
		return guessSnapshot{}, err
	}

	snap := guessSnapshot{
		Items:       []GuessSong{},
		Artists:     []GuessArtist{},
		LocalPlays:  t.localPlays,
		OnlinePlays: t.onlinePlays,
		Favorites:   t.favorites,
	}
	for _, ar := range t.artists {
		if len(snap.Artists) >= 6 {
			break
		}
		snap.Artists = append(snap.Artists, GuessArtist{
			Name:   ar.Name,
			Weight: float64(int(ar.Weight*10+0.5)) / 10,
		})
	}

	// 一个偏好都没有：新账号或刚装好 App。给点能听的，别给空白页。
	if len(t.artists) == 0 {
		snap.Items = a.coldStartGuess(ctx, limit, libraryOK)
		return snap, nil
	}

	seeds := t.artists
	if len(seeds) > maxGuessArtists {
		seeds = seeds[:maxGuessArtists]
	}

	// 每个歌手两路候选：本地库里的旧歌、在线搜到的新歌。
	// 在线搜索是本流程唯一的慢操作，限并发 3，别把 SQMusic 打满。
	buckets := make([]guessBucket, len(seeds))

	// 没配 SQMusic 时（或配置里一个音源都没启用）就别去搜了：
	// 每次搜索都要等连接超时，8 个歌手串下来能把一次构建拖到一分钟。
	_, pluginErr := a.pluginConfig(ctx)
	onlineOK := pluginErr == nil && len(a.enabledSources(ctx)) > 0

	sem := make(chan struct{}, 3)
	var wg sync.WaitGroup
	for i, ar := range seeds {
		buckets[i].seed = ar
		if libraryOK {
			buckets[i].local = a.localCandidates(ctx, ar.Name, t.heardLocal, 4)
		}

		if !onlineOK {
			continue
		}
		wg.Add(1)
		go func(i int, ar tasteArtist) {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()

			sctx, cancel := context.WithTimeout(ctx, 12*time.Second)
			defer cancel()
			buckets[i].online = a.onlineCandidates(sctx, ar.Name, t.heardOnline, 4)
		}(i, ar)
	}
	wg.Wait()

	// 排查推荐「少了某个歌手」时最有用的一句话：设 GUESS_DEBUG=1 就能看到
	// 每个人两路候选各拿到多少条，不必去猜是搜索失败还是被去重吃掉。
	if os.Getenv("GUESS_DEBUG") != "" {
		for i := range buckets {
			log.Printf("guess %s: seed=%s local=%d online=%d", user, buckets[i].seed.Name,
				len(buckets[i].local), len(buckets[i].online))
		}
	}

	snap.Items = mergeGuess(buckets, limit)

	// 还不够就用曲库里「最久没听」的补满：至少不让首页空着。
	// 无本地曲库权限时跳过这一段：补进来的本地歌对普通用户是"点不开的死链"。
	if libraryOK && len(snap.Items) < limit {
		seen := map[string]bool{}
		for _, s := range snap.Items {
			seen[guessKey(s.Title, s.Artist)] = true
		}
		for _, s := range a.localCandidates(ctx, "", t.heardLocal, limit) {
			if len(snap.Items) >= limit {
				break
			}
			k := guessKey(s.Title, s.Artist)
			if seen[k] {
				continue
			}
			seen[k] = true
			snap.Items = append(snap.Items, s)
		}
	}
	return snap, nil
}

// guessBucket 是一个歌手的候选池。
type guessBucket struct {
	seed   tasteArtist
	local  []GuessSong
	online []GuessSong
}

// mergeGuess 按歌手权重轮流出牌：每轮本地 1 + 在线 1。
//
// 这样列表里既有「你自己的老歌」也有「没听过的新歌」，不会一整段同源；
// 权重高的歌手排在前面，用户第一眼看到的就是最像他的。
// 抽成纯函数是为了能测——顺序错了用户会觉得推荐很蠢。
func mergeGuess(buckets []guessBucket, limit int) []GuessSong {
	out := make([]GuessSong, 0, limit)
	seen := map[string]bool{}

	push := func(s GuessSong) bool {
		if len(out) >= limit || s.Title == "" {
			return false
		}
		k := guessKey(s.Title, s.Artist)
		if seen[k] {
			return false
		}
		seen[k] = true
		out = append(out, s)
		return true
	}

	// 每个歌手两个游标。被去重的条目（比如在线搜到的「浮夸」本地已经有了）
	// 就地跳过、继续看下一条，否则这一轮会出现两首同歌手的歌挨在一起。
	li := make([]int, len(buckets))
	oi := make([]int, len(buckets))
	take := func(list []GuessSong, cur *int) bool {
		for *cur < len(list) {
			s := list[*cur]
			*cur = *cur + 1
			if push(s) {
				return true
			}
		}
		return false
	}

	for round := 0; round < 8; round++ {
		if len(out) >= limit {
			break
		}
		progress := false
		for i := range buckets {
			if len(out) >= limit {
				break
			}
			if take(buckets[i].local, &li[i]) {
				progress = true
			}
			if take(buckets[i].online, &oi[i]) {
				progress = true
			}
		}
		if !progress {
			break
		}
	}
	return out
}

// localCandidates 取本地曲库里这个歌手的歌。artist 为空表示不限歌手。
//
// 排序刻意偏向「有封面、时长正常、最近改过」的：曲库里常有同一张专辑的
// 重复文件或试听片段，按这个顺序排，至少推出来的是能听的完整版。
func (a *App) localCandidates(ctx context.Context, artist string, heard map[int64]bool, n int) []GuessSong {
	rows, err := a.db.QueryContext(ctx, `
		SELECT `+trackSelect+` FROM tracks t
		WHERE ($1 = '' OR lower(trim(t.artist)) = lower(trim($1))
		       OR lower(t.artist) LIKE '%' || lower(trim($1)) || '%')
		  AND t.duration_ms > 45000
		ORDER BY (t.cover_hash <> '') DESC, t.updated_at DESC, t.id DESC
		LIMIT $2`, artist, n*4)
	if err != nil {
		return nil
	}
	defer rows.Close()

	out := make([]GuessSong, 0, n)
	for rows.Next() {
		tr, err := scanTrack(rows)
		if err != nil {
			break
		}
		if heard[tr.ID] {
			continue
		}
		reason := "在你曲库里，很久没听了"
		if artist != "" {
			reason = "因为你常听 " + artist
		}
		out = append(out, GuessSong{
			Kind:       "local",
			Title:      tr.Title,
			Artist:     tr.Artist,
			Album:      tr.Album,
			DurationMs: tr.DurationMS,
			Reason:     reason,
			Seed:       artist,
			LocalID:    tr.ID,
			Format:     tr.Format,
			HasCover:   tr.HasCover,
		})
		if len(out) >= n {
			break
		}
	}
	return out
}

// onlineCandidates 去 SQMusic 按歌手搜一批。搜不到、没配置、超时都只返回 nil：
// 推荐是锦上添花，不能因为在线音源挂了就让整个接口失败。
func (a *App) onlineCandidates(ctx context.Context, artist string, heard map[string]bool, n int) []GuessSong {
	src := a.defaultSource(ctx)
	items := a.searchCandidates(ctx, src, "", artist, n*3)
	if os.Getenv("GUESS_DEBUG") != "" {
		log.Printf("guess online seed=%q src=%s raw=%d", artist, src, len(items))
	}
	if len(items) == 0 {
		return nil
	}
	out := make([]GuessSong, 0, n)
	for _, s := range items {
		if s.Title == "" || s.ID == "" || !artistMatches(s.Artist, artist) {
			continue
		}
		if heard[guessKey(s.Title, s.Artist)] {
			continue
		}
		out = append(out, GuessSong{
			Kind:       "online",
			Title:      s.Title,
			Artist:     s.Artist,
			Album:      s.Album,
			DurationMs: s.DurationMs,
			Reason:     "因为你常听 " + artist,
			Seed:       artist,
			Source:     s.Source,
			SongID:     s.ID,
			Quality:    s.Quality,
			CoverURL:   s.Cover,
		})
		if len(out) >= n {
			break
		}
	}
	return out
}

// coldStartGuess 没有口味数据时的兜底：曲库最新入库的一批，
// 不够再拿榜单缓存里的热门补上。
func (a *App) coldStartGuess(ctx context.Context, limit int, libraryOK bool) []GuessSong {
	var out []GuessSong
	if libraryOK {
		out = a.localCandidates(ctx, "", map[int64]bool{}, limit)
		for i := range out {
			out[i].Reason = "最近入库"
		}
		if len(out) >= limit {
			return out
		}
	}
	if out == nil {
		out = []GuessSong{}
	}

	var raw []byte
	if err := a.db.QueryRowContext(ctx,
		`SELECT payload FROM rank_cache ORDER BY fetched_at DESC LIMIT 1`).Scan(&raw); err != nil {
		return out
	}
	var s rankSnapshot
	if json.Unmarshal(raw, &s) != nil {
		return out
	}
	seen := map[string]bool{}
	for _, it := range out {
		seen[guessKey(it.Title, it.Artist)] = true
	}
	for _, song := range s.Items {
		if len(out) >= limit {
			break
		}
		k := guessKey(song.Title, song.Artist)
		if k == "" || seen[k] {
			continue
		}
		seen[k] = true
		out = append(out, GuessSong{
			Kind:       "online",
			Title:      song.Title,
			Artist:     song.Artist,
			Album:      song.Album,
			DurationMs: song.DurationMs,
			Reason:     "近期热门",
			Source:     song.Source,
			SongID:     song.ID,
			Quality:    song.Quality,
			CoverURL:   song.Cover,
		})
	}
	return out
}

// ---------------------------------------------------------------- 小工具

type trackBrief struct {
	format   string
	hasCover bool
}

// trackBriefs 一次取回一批本地曲目的格式与封面有无。
func (a *App) trackBriefs(ctx context.Context, ids []int64) map[int64]trackBrief {
	out := map[int64]trackBrief{}
	if len(ids) == 0 {
		return out
	}
	rows, err := a.db.QueryContext(ctx,
		`SELECT id, format, (cover_hash <> '') FROM tracks WHERE id = ANY($1)`, ids)
	if err != nil {
		return out
	}
	defer rows.Close()
	for rows.Next() {
		var id int64
		var b trackBrief
		if rows.Scan(&id, &b.format, &b.hasCover) == nil {
			out[id] = b
		}
	}
	return out
}

// guessKey 是「同一首歌」的判据：歌名 + 首歌手，忽略大小写和多余空格。
// 不用 id：同一首歌在 QQ / 酷我 / 本地各有各的 id。
func guessKey(title, artist string) string {
	return strings.ToLower(strings.TrimSpace(title)) + "|" +
		strings.ToLower(strings.TrimSpace(firstArtistName(artist)))
}

// artistMatches 判断候选的歌手串里有没有目标歌手。
// 候选常是「周杰伦 / 费玉清」，所以拆开逐个比。
func artistMatches(cand, seed string) bool {
	s := strings.ToLower(strings.TrimSpace(seed))
	if s == "" {
		return false
	}
	for _, one := range splitArtists(cand) {
		a := strings.ToLower(strings.TrimSpace(one))
		if a == "" {
			continue
		}
		if a == s || strings.Contains(a, s) || strings.Contains(s, a) {
			return true
		}
	}
	return false
}
