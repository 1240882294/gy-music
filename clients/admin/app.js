const API = location.origin.includes(':8081') ? 'http://' + location.hostname + ':8080' : '';

const App = {
  token: localStorage.getItem('ms_token') || '',
  plugin: null,
  users: [],
  editingUser: null,

  // ---------------- 基础 ----------------
  async api(path, opts = {}) {
    const res = await fetch(API + path, {
      ...opts,
      headers: {
        'Content-Type': 'application/json',
        ...(this.token ? { Authorization: 'Bearer ' + this.token } : {}),
        ...(opts.headers || {}),
      },
    });
    const text = await res.text();
    let data = null;
    try { data = text ? JSON.parse(text) : null; } catch { data = { raw: text }; }
    if (!res.ok) throw new Error((data && (data.message || data.error)) || ('HTTP ' + res.status));
    return data;
  },

  toast(msg, kind = 'ok') {
    const el = document.getElementById('toast');
    el.textContent = msg;
    el.className = 'toast ' + kind;
    clearTimeout(this._t);
    this._t = setTimeout(() => el.classList.add('hidden'), 3000);
  },

  // ---------------- 登录 ----------------
  async login(e) {
    e.preventDefault();
    const btn = e.target.querySelector('button');
    btn.disabled = true;
    try {
      const r = await this.api('/api/v1/auth/login', {
        method: 'POST',
        body: JSON.stringify({
          username: document.getElementById('lg-user').value.trim(),
          password: document.getElementById('lg-pass').value,
        }),
      });
      this.token = r.token;
      localStorage.setItem('ms_token', r.token);
      this.enter();
    } catch (err) {
      document.getElementById('lg-err').textContent = err.message;
    } finally {
      btn.disabled = false;
    }
    return false;
  },

  logout() {
    localStorage.removeItem('ms_token');
    clearInterval(this._logTimer);
    this.token = '';
    document.getElementById('app').classList.add('hidden');
    document.getElementById('login').classList.remove('hidden');
  },

  enter() {
    document.getElementById('login').classList.add('hidden');
    document.getElementById('app').classList.remove('hidden');
    document.querySelectorAll('.nav-item').forEach((el) => {
      el.onclick = () => this.nav(el.dataset.page);
    });
    this.nav('overview');
  },

  nav(page) {
    document.querySelectorAll('.nav-item').forEach((el) =>
      el.classList.toggle('active', el.dataset.page === page));
    document.querySelectorAll('.page').forEach((el) =>
      el.classList.toggle('hidden', el.id !== 'page-' + page));
    if (page === 'overview') this.loadOverview();
    if (page === 'library') this.loadTracks();
    if (page === 'plugins') this.loadPlugins();
    if (page === 'users') { this.loadUsers(); this.loadLibraryAccess(); this.checkLibCompat(); }
    if (page === 'downloads') this.loadDownloads();
    if (page === 'logs') this.loadLogs();
    if (page === 'settings') { this.loadSystemInfo(); this.loadNetwork(); }
    if (page === 'update') this.checkUpdate();
  },

  // ---------------- 概览 ----------------
  async loadOverview() {
    try {
      const info = await this.api('/api/v1/system/info');
      const s = info.library || {};
      document.getElementById('ver').textContent = 'v' + info.version;
      const fmt = (n) => (n || 0).toLocaleString('zh-CN');
      const size = (b) => {
        const u = ['B', 'KB', 'MB', 'GB', 'TB'];
        let i = 0, v = b || 0;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return v.toFixed(v >= 100 || i === 0 ? 0 : 1) + ' ' + u[i];
      };
      document.getElementById('stats').innerHTML = [
        ['曲目', fmt(s.tracks)],
        ['歌手', fmt(s.artists)],
        ['专辑', fmt(s.albums)],
        ['占用空间', size(s.totalSizeBytes)],
      ].map(([k, v]) => `<div class="stat"><div class="k">${k}</div><div class="v">${v}</div></div>`).join('');

      const p = (info.plugins || [])[0] || {};
      const badge = p.configured
        ? '<span class="badge ok">已配置</span>'
        : '<span class="badge warn">未配置</span>';
      document.getElementById('plugin-status').innerHTML = `
        <div class="r"><span>SQMusic 下载器</span><span>${badge}</span></div>
        <div class="r"><span>音乐目录</span><span>${info.musicDir}</span></div>
        <div class="r"><span>扫描状态</span><span>${s.scanning ? '进行中…' : (s.lastScanAt ? new Date(s.lastScanAt).toLocaleString('zh-CN') : '尚未扫描')}</span></div>
        <div class="r"><span>服务版本</span><span>v${info.version} · ${info.build}</span></div>`;
    } catch (err) {
      this.toast('加载失败：' + err.message, 'fail');
    }
  },

  // ---------------- 曲库 ----------------
  async scan() {
    try {
      await this.api('/api/v1/library/scan', { method: 'POST' });
      this.toast('扫描已开始');
      setTimeout(() => { if (!document.getElementById('page-overview').classList.contains('hidden')) this.loadOverview(); }, 1500);
      setTimeout(() => { if (!document.getElementById('page-library').classList.contains('hidden')) this.loadTracks(); }, 2500);
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },

  async loadTracks() {
    const q = (document.getElementById('lib-q') || {}).value || '';
    try {
      const r = await this.api('/api/v1/library/tracks?limit=100&q=' + encodeURIComponent(q));
      const rows = document.getElementById('track-rows');
      if (!r.items.length) {
        rows.innerHTML = '<tr><td colspan="7" class="muted center">暂无曲目，点击"扫描"</td></tr>';
        return;
      }
      const size = (b) => (b / 1048576).toFixed(1) + ' MB';
      rows.innerHTML = r.items.map((t, i) => `
        <tr>
          <td class="muted">${i + 1}</td>
          <td>${esc(t.title)}</td>
          <td class="muted">${esc(t.artist || '—')}</td>
          <td class="muted">${esc(t.album || '—')}</td>
          <td><span class="badge off">${esc(t.format)}</span></td>
          <td class="muted">${size(t.sizeBytes)}</td>
          <td><button class="btn text" style="color:#f2657a" onclick="App.delTrack(${t.id}, '${esc(t.title).replace(/'/g, "")}')">删除</button></td>
        </tr>`).join('');
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },

  /**
   * 删除一首歌：数据库记录 + 磁盘文件一起删。
   * 后台是管理员入口，不做二次角色判断；服务端仍会校验。
   */
  async delTrack(id, title) {
    if (!confirm(`删除《${title || '这首歌'}》？\n\n服务器上的音频文件会一起删除，所有设备都听不到了。`)) return;
    try {
      const r = await this.api('/api/v1/library/tracks/' + id + '?file=1', { method: 'DELETE' });
      this.toast(r && r.fileDeleted ? '已删除，含磁盘文件' : '记录已删，文件未删（可能已不存在）', 'ok');
      this.loadTracks();
    } catch (err) {
      this.toast('删除失败：' + err.message, 'fail');
    }
  },

  // ---------------- 插件 ----------------
  async loadPlugins() {
    try {
      const r = await this.api('/api/v1/plugins');
      const p = r.items[0];
      this.plugin = p;
      const configured = !!p.baseUrl;
      document.getElementById('plugin-grid').innerHTML = `
        <div class="plugin-card">
          <div class="plugin-top">
            <div class="plugin-ico">S</div>
            <div class="plugin-meta">
              <b>${esc(p.name)}</b>
              <p>${configured ? esc(p.baseUrl) : '未配置后端 API 地址'}</p>
            </div>
          </div>
          <div class="rows">
            <div class="r"><span>状态</span><span>${configured
              ? (p.lastTestOk ? '<span class="badge ok">连接正常</span>' : '<span class="badge warn">待测试</span>')
              : '<span class="badge off">未配置</span>'}</span></div>
            <div class="r"><span>启用音源</span><span>${(p.sources || []).filter(s => s.enabled).length} / ${(p.sources || []).length}</span></div>
          </div>
          <div class="plugin-actions">
            <button class="btn ghost" style="flex:1" onclick="App.openModal()">配置插件</button>
          </div>
        </div>`;
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },

  openModal() {
    const p = this.plugin || { name: 'SQMusic', baseUrl: '', sources: [] };
    document.getElementById('pl-name').value = p.name || 'SQMusic';
    document.getElementById('pl-url').value = p.baseUrl || '';
    document.getElementById('pl-user').value = p.username || '';
    document.getElementById('pl-pass').value = p.password || '';
    document.getElementById('pl-result').className = 'test-result hidden';
    this.renderSources(p.sources || []);
    document.getElementById('modal').classList.remove('hidden');
  },

  closeModal() {
    document.getElementById('modal').classList.add('hidden');
  },

  renderSources(sources) {
    document.getElementById('pl-sources').innerHTML = sources.map((s) => `
      <div class="src">
        <input type="checkbox" id="src-${s.id}" data-id="${s.id}" ${s.enabled ? 'checked' : ''}>
        <label for="src-${s.id}">${esc(s.label)}</label>
        <button class="t" id="t-${s.id}" onclick="App.testSource('${s.id}')">测试</button>
      </div>`).join('');
  },

  collect() {
    const sources = [...document.querySelectorAll('#pl-sources input[type=checkbox]')].map((el) => {
      const id = el.dataset.id;
      const label = el.parentElement.querySelector('label').textContent.trim();
      return { id, label, enabled: el.checked };
    });
    return {
      name: document.getElementById('pl-name').value.trim() || 'SQMusic',
      baseUrl: document.getElementById('pl-url').value.trim().replace(/\/+$/, ''),
      username: document.getElementById('pl-user').value.trim(),
      password: document.getElementById('pl-pass').value,
      enabled: true,
      sources,
    };
  },

  showResult(ok, html) {
    const el = document.getElementById('pl-result');
    el.className = 'test-result ' + (ok ? 'ok' : 'fail');
    el.innerHTML = html;
  },

  async testSource(id) {
    const btn = document.getElementById('t-' + id);
    btn.textContent = '测试中…';
    btn.className = 't';
    const body = this.collect();
    // 先保存再测，否则后端读到的是旧地址
    try {
      await this.api('/api/v1/plugins/sqmusic', { method: 'PUT', body: JSON.stringify(body) });
      const r = await this.api('/api/v1/plugins/sqmusic/test', {
        method: 'POST', body: JSON.stringify({ source: id }),
      });
      btn.textContent = r.ok ? '可用' : '失败';
      btn.className = 't ' + (r.ok ? 'ok' : 'fail');
      this.showResult(r.ok, r.ok
        ? `音源 <b>${esc(id)}</b> 可用 · ${r.latencyMs}ms · 返回 ${r.sample ?? 0} 条`
        : `音源 <b>${esc(id)}</b> 不可用：${esc(r.error || '')}`);
    } catch (err) {
      btn.textContent = '失败';
      btn.className = 't fail';
      this.showResult(false, esc(err.message));
    }
  },

  async testPlugin() {
    const btn = document.getElementById('btn-test-all');
    btn.disabled = true;
    btn.textContent = '测试中…';
    try {
      await this.api('/api/v1/plugins/sqmusic', { method: 'PUT', body: JSON.stringify(this.collect()) });
      const r = await this.api('/api/v1/plugins/sqmusic/test', { method: 'POST', body: '{}' });
      if (r.ok) {
        btn.textContent = '连接正常';
        btn.className = 'btn ghost';
        this.showResult(true,
          `连接成功 · ${r.latencyMs}ms · HTTP ${r.httpStatus}${r.version ? ' · 版本 ' + esc(String(r.version).slice(0, 40)) : ''}` +
          ` · 鉴权：${r.auth === 'ok' ? '通过' : '未填写账号'}`);
      } else {
        btn.textContent = '测试连接';
        this.showResult(false, '连接失败：' + esc(r.error || ''));
      }
    } catch (err) {
      btn.textContent = '测试连接';
      this.showResult(false, esc(err.message));
    } finally {
      btn.disabled = false;
    }
  },

  async savePlugin() {
    try {
      await this.api('/api/v1/plugins/sqmusic', { method: 'PUT', body: JSON.stringify(this.collect()) });
      this.toast('配置已保存');
      this.closeModal();
      this.loadPlugins();
    } catch (err) {
      this.toast('保存失败：' + err.message, 'fail');
    }
  },

  // ---------------- 用户 ----------------
  /**
   * 本地曲库授权。
   *
   * 这是「服务端主人」和「来蹭号的朋友」之间唯一的边界，而且**按账号**给：
   * 每个人后面一个开关，谁能看硬盘上的文件、谁只能在线听歌，互不影响。
   * 页面顶部那对按钮只是批量操作，个体差异随时可以再单独调。
   */
  async loadLibraryAccess() {
    try {
      const r = await this.api('/api/v1/system/library-access');
      this.libStats = { granted: r.granted || 0, total: r.total || 0 };
    } catch (err) {
      const el = document.getElementById('lib-access-stat');
      if (el) el.textContent = '读取失败：' + err.message;
      return;
    }
    this.paintLibraryAccess();
  },

  paintLibraryAccess() {
    const el = document.getElementById('lib-access-stat');
    if (!el) return;
    const s = this.libStats || { granted: 0, total: 0 };
    el.textContent = s.total
      ? `当前 ${s.granted} / ${s.total} 个普通用户拥有本地曲库权限`
      : '还没有普通用户账号';
  },

  async setAllLibraryAccess(enabled) {
    try {
      await this.api('/api/v1/system/library-access', {
        method: 'PUT',
        body: JSON.stringify({ enabled }),
      });
      this.toast(enabled ? '已允许全部普通用户查看本地曲库' : '已收回全部普通用户的曲库权限');
      this.loadLibraryAccess();
      this.loadUsers();
    } catch (err) {
      this.toast('设置失败：' + err.message, 'fail');
    }
  },

  /**
   * 后台和 server 是两个镜像，各自更新，允许一新一旧。
   *
   * 逐个授权是 0.10.21 才有的接口，旧服务端会回「no route for PUT …」。
   * 那行字对使用者毫无意义，所以这里提前把版本摆出来，并给一个能点的升级入口。
   */
  verAtLeast(a, b) {
    const pa = String(a || '').replace(/^v/, '').split('.');
    const pb = String(b || '').replace(/^v/, '').split('.');
    for (let i = 0; i < 3; i++) {
      const x = parseInt(pa[i] || '0', 10) || 0;
      const y = parseInt(pb[i] || '0', 10) || 0;
      if (x > y) return true;
      if (x < y) return false;
    }
    return true;
  },

  async checkLibCompat() {
    const box = document.getElementById('lib-stale');
    if (!box) return;
    try {
      const info = await this.api('/api/v1/system/info');
      const cur = info.version || '';
      const ok = this.verAtLeast(cur, '0.10.21');
      box.style.display = ok ? 'none' : '';
      if (!ok) {
        const el = document.getElementById('lib-stale-ver');
        if (el) el.textContent = 'v' + cur;
      }
    } catch {
      // 探测失败就当没事，等用户真点的时候再兜
    }
  },

  showLibStale(ver) {
    const box = document.getElementById('lib-stale');
    if (box) {
      box.style.display = '';
      const el = document.getElementById('lib-stale-ver');
      if (el && ver) el.textContent = 'v' + ver;
    }
  },

  async setUserLibrary(id, allowed) {
    try {
      await this.api('/api/v1/users/' + id + '/library-access', {
        method: 'PUT',
        body: JSON.stringify({ allowed }),
      });
      this.toast(allowed ? '已授权查看本地曲库' : '已收回该账号的曲库权限');
      this.loadUsers();
      this.loadLibraryAccess();
    } catch (err) {
      if (/no route|not found|404/i.test(err.message || '')) {
        this.showLibStale();
        this.toast('服务端版本较旧，还不支持逐个授权；请先点上方「去升级服务端」', 'fail');
        return;
      }
      this.toast(err.message, 'fail');
    }
  },

  async loadUsers() {
    try {
      const r = await this.api('/api/v1/users');
      this.users = r.items || [];
      const rows = document.getElementById('user-rows');
      if (!this.users.length) {
        rows.innerHTML = '<tr><td colspan="6" class="muted center">还没有用户</td></tr>';
        return;
      }
      rows.innerHTML = this.users.map((u) => `
        <tr>
          <td><b>${esc(u.username)}</b></td>
          <td class="muted">${esc(u.displayName || '—')}</td>
          <td>${u.role === 'admin'
            ? '<span class="badge ok">管理员</span>'
            : '<span class="badge off">普通用户</span>'}</td>
          <td class="muted">${u.lastLoginAt ? new Date(u.lastLoginAt).toLocaleString('zh-CN') : '从未登录'}</td>
          <td>${u.role === 'admin'
            ? '<span class="badge ok">默认允许</span>'
            : (u.libraryAccess
              ? `<button class="link-btn ok" onclick="App.setUserLibrary(${u.id}, false)">已允许 · 点击收回</button>`
              : `<button class="link-btn" onclick="App.setUserLibrary(${u.id}, true)">未允许 · 点击授权</button>`)}</td>
          <td class="right">
            <button class="link-btn" onclick="App.openUserModal(${u.id})">重置密码</button>
            <button class="link-btn danger" onclick="App.deleteUser(${u.id},'${esc(u.username)}')">删除</button>
          </td>
        </tr>`).join('');
    } catch (err) {
      document.getElementById('user-rows').innerHTML =
        `<tr><td colspan="6" class="muted center">${esc(err.message)}</td></tr>`;
    }
  },

  openUserModal(id) {
    const u = id ? this.users.find((x) => x.id === id) : null;
    this.editingUser = u || null;
    document.getElementById('user-modal-title').textContent = u ? '编辑用户 · ' + u.username : '新建用户';
    document.getElementById('u-name').value = u ? u.username : '';
    document.getElementById('u-name').disabled = !!u;
    document.getElementById('u-display').value = u ? (u.displayName || '') : '';
    document.getElementById('u-pass').value = '';
    document.getElementById('u-pass-label').textContent = u ? '新密码（留空则不修改）' : '密码';
    document.getElementById('u-role').value = u ? u.role : 'user';
    document.getElementById('u-result').className = 'test-result hidden';
    document.getElementById('user-modal').classList.remove('hidden');
    setTimeout(() => document.getElementById('u-pass').focus(), 50);
  },

  closeUserModal() {
    document.getElementById('user-modal').classList.add('hidden');
  },

  async saveUser() {
    const el = document.getElementById('u-result');
    const name = document.getElementById('u-name').value.trim();
    const pass = document.getElementById('u-pass').value;
    const body = {
      displayName: document.getElementById('u-display').value.trim(),
      role: document.getElementById('u-role').value,
    };
    if (pass) body.password = pass;

    try {
      if (this.editingUser) {
        await this.api('/api/v1/users/' + this.editingUser.id, {
          method: 'PATCH', body: JSON.stringify(body),
        });
        this.toast('已更新 ' + this.editingUser.username);
      } else {
        if (!name) throw new Error('请填写用户名');
        if (pass.length < 6) throw new Error('密码至少 6 位');
        body.username = name;
        await this.api('/api/v1/users', { method: 'POST', body: JSON.stringify(body) });
        this.toast('已创建用户 ' + name);
      }
      this.closeUserModal();
      this.loadUsers();
    } catch (err) {
      el.className = 'test-result fail';
      el.textContent = err.message;
    }
  },

  async deleteUser(id, name) {
    if (!confirm(`确定删除用户「${name}」？该操作不可撤销。`)) return;
    try {
      await this.api('/api/v1/users/' + id, { method: 'DELETE' });
      this.toast('已删除 ' + name);
      this.loadUsers();
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },

  // ---------------- 网络 ----------------
  async loadNetwork() {
    try {
      const n = await this.api('/api/v1/system/network');
      document.getElementById('net-public').value = n.publicUrl || '';
      document.getElementById('net-lan').value = (n.lanUrls || []).join(', ');
      const rows = [
        ['当前访问来自', n.network === 'lan' ? '局域网' : n.network === 'wan' ? '公网' : '未知'],
        ['客户端 IP', n.clientIp || '—'],
        ['本机内网地址', (n.lanUrls || []).join('、') || '未检测到'],
      ];
      document.getElementById('net-info').innerHTML = rows
        .map(([k, v]) => `<div class="r"><span>${k}</span><span>${esc(String(v))}</span></div>`).join('');
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },

  async saveNetwork() {
    const url = document.getElementById('net-public').value.trim();
    const lan = document.getElementById('net-lan').value.trim();
    try {
      await this.api('/api/v1/system/network', { method: 'PUT', body: JSON.stringify({ publicUrl: url, lanUrls: lan }) });
      document.getElementById('net-hint').textContent = '已保存';
      this.loadNetwork();
    } catch (err) {
      document.getElementById('net-hint').textContent = err.message;
    }
  },

  // ---------------- 版本与更新 ----------------
  async checkUpdate(manual) {
    const badge = document.getElementById('ver-badge');
    const acts = document.getElementById('ver-actions');
    if (manual) {
      badge.innerHTML = '<span class="badge off">检查中…</span>';
      acts.innerHTML = '';
    }
    try {
      const u = await this.api('/api/v1/system/update/check');
      this.update = u;
      document.getElementById('ver-current').textContent = 'v' + u.current;

      if (u.error) {
        badge.innerHTML = '<span class="badge off">无法获取版本清单</span>';
      } else if (u.hasUpdate) {
        badge.innerHTML = `<span class="badge ok">可更新至 v${esc(u.latest)}</span>`;
      } else {
        badge.innerHTML = '<span class="badge off">已是最新</span>';
      }

      const meta = [
        ['最新版本', u.latest ? 'v' + u.latest : '—'],
        ['发布通道', u.channel || 'stable'],
        ['发布时间', u.releasedAt ? new Date(u.releasedAt).toLocaleString('zh-CN') : '—'],
        ['镜像', u.image || '—'],
      ];
      document.getElementById('ver-meta').innerHTML = meta
        .map(([k, v]) => `<div class="r"><span>${k}</span><span class="mono">${esc(String(v))}</span></div>`)
        .join('');

      if (u.notes) {
        document.getElementById('ver-meta').innerHTML +=
          `<div class="r" style="align-items:flex-start"><span>更新说明</span><span style="max-width:60%;white-space:pre-wrap">${esc(u.notes)}</span></div>`;
      }
      if (u.error) {
        document.getElementById('ver-meta').innerHTML +=
          `<div class="r"><span>错误</span><span class="muted">${esc(u.error)}</span></div>`;
      }

      if (u.hasUpdate) {
        acts.innerHTML = `<button class="btn primary" onclick="App.applyUpdate()">立即更新到 v${esc(u.latest)}</button>
          <span class="muted small">基于 Watchtower；未启用时会给出命令</span>`;
      }

      const rows = (u.assets || []).map((a) => `
        <tr>
          <td>${esc(a.platform)}</td>
          <td class="muted">${esc(a.arch || '—')}</td>
          <td class="mono small">${esc(a.name)}</td>
          <td class="muted">${a.size ? (a.size / 1048576).toFixed(1) + ' MB' : '—'}</td>
          <td class="right"><a class="link-btn" href="/api/v1/system/update/download?platform=${encodeURIComponent(a.platform)}&arch=${encodeURIComponent(a.arch || '')}">下载</a></td>
        </tr>`).join('');
      document.getElementById('ver-assets').innerHTML =
        rows || '<tr><td colspan="5" class="muted center">该版本没有附带安装包</td></tr>';

      if (manual) this.toast(u.hasUpdate ? '发现新版本 v' + u.latest : '已是最新版本');
    } catch (err) {
      badge.innerHTML = '<span class="badge off">检查失败</span>';
      this.toast(err.message, 'fail');
    }
  },

  async applyUpdate() {
    if (!confirm('将拉取新镜像并重建容器，播放中的连接会断开约 10 秒。继续？')) return;
    try {
      const r = await this.api('/api/v1/system/update/apply', { method: 'POST' });
      if (r.started) {
        this.toast('已触发更新，容器将在 30 秒内重建');
        setTimeout(() => this.checkUpdate(), 35000);
      } else if (r.manual) {
        this.showCommand(r.message, r.command);
      } else {
        this.toast(r.message || '未触发更新');
      }
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },

  showCommand(msg, cmd) {
    const el = document.getElementById('ver-actions');
    el.innerHTML = `<div class="cmd-box"><div class="muted small">${esc(msg)}</div>
      <code>${esc(cmd)}</code>
      <button class="btn text" onclick="navigator.clipboard.writeText('${esc(cmd)}')">复制</button></div>`;
  },

  // ---------------- 下载 ----------------
  /**
   * 下载任务只展示「哪首歌、什么音质、成功还是失败」。
   * 上游 SQMusic 的 download_info 实体字段很多，界面不该照搬它的内部结构。
   */
  async loadDownloads() {
    const rows = document.getElementById('dl-rows');
    const note = document.getElementById('dl-note');
    rows.innerHTML = '<tr><td colspan="6" class="muted center">加载中…</td></tr>';
    note.classList.add('hidden');
    try {
      const r = await this.api('/api/v1/downloads');
      this.downloads = r;
      document.getElementById('dl-summary').textContent = r.summary
        ? `共 ${r.summary.total} · 成功 ${r.summary.success} · 失败 ${r.summary.failed} · 进行中 ${r.summary.running + r.summary.waiting}`
        : '';

      if (r.note) {
        note.classList.remove('hidden');
        document.getElementById('dl-note-text').textContent = r.note;
      }
      if (!r.items || !r.items.length) {
        rows.innerHTML = '<tr><td colspan="6" class="muted center">还没有下载任务</td></tr>';
        return;
      }

      const badgeMap = {
        success: ['ok', '成功'],
        error: ['err', '失败'],
        loading: ['warn', '下载中'],
        supplement: ['warn', '补充下载'],
        retry: ['warn', '等待重试'],
        waiting: ['off', '排队中'],
        unknown: ['off', '未知'],
      };
      rows.innerHTML = r.items.map((t) => {
        const [cls, text] = badgeMap[t.status] || ['off', t.statusText || t.status];
        const label = t.statusText && t.statusText !== text ? `${text} · ${esc(t.statusText)}` : text;
        const name = esc(t.title) + (t.album ? `<div class="muted small">${esc(t.album)}</div>` : '');
        return `<tr>
          <td>${name}</td>
          <td class="muted">${esc(t.artist || '—')}</td>
          <td>${t.quality ? `<span class="badge off">${esc(t.quality)}</span>` : '<span class="muted">—</span>'}</td>
          <td><span class="badge ${cls}">${label}</span></td>
          <td class="muted small">${esc((t.updatedAt || '').slice(5, 16) || '—')}</td>
          <td class="muted small">${t.message ? esc(t.message) : '—'}</td>
        </tr>`;
      }).join('');
    } catch (err) {
      rows.innerHTML = `<tr><td colspan="6" class="muted center">加载失败：${esc(err.message)}</td></tr>`;
    }
  },

  // 原始返回默认不加载：正常用不到，还会把几十 KB 的实体字段拖下来
  onRawToggle() {
    const d = document.getElementById('dl-details');
    if (!d.open || this._rawLoaded) return;
    this._rawLoaded = true;
    this.loadDownloadsRaw();
  },

  async loadDownloadsRaw() {
    const el = document.getElementById('dl-raw');
    el.textContent = '加载中…';
    try {
      const r = await this.api('/api/v1/downloads?raw=1');
      el.textContent = r.raw ? JSON.stringify(r.raw, null, 2) : '上游没有返回内容';
    } catch (err) {
      el.textContent = '加载失败：' + err.message;
    }
  },

  // ---------------- 日志 ----------------
  async loadLogs() {
    const el = document.getElementById('log-list');
    const level = (document.getElementById('log-level') || {}).value || 'all';
    try {
      const r = await this.api('/api/v1/system/logs?limit=400&level=' + encodeURIComponent(level));
      this.logs = r.items || [];
      if (!this.logs.length) {
        el.innerHTML = '<div class="empty-note">这个级别下没有日志</div>';
        return;
      }
      // 最新的在上面，省得每次都滚到底部
      el.innerHTML = this.logs.slice().reverse().map((e) => `
        <div class="log-row">
          <span class="t">${esc((e.time || '').slice(11))}</span>
          <span class="lv ${esc(e.level)}">${esc(e.level)}</span>
          <span class="m">${esc(e.msg)}</span>
        </div>`).join('');
    } catch (err) {
      el.innerHTML = `<div class="empty-note">加载失败：${esc(err.message)}</div>`;
    }
  },

  toggleLogAuto() {
    const on = document.getElementById('log-auto').checked;
    clearInterval(this._logTimer);
    if (on) this._logTimer = setInterval(() => this.loadLogs(), 5000);
  },

  copyLogs() {
    const text = (this.logs || []).map((e) => `${e.time} [${e.level}] ${e.msg}`).join('\n');
    navigator.clipboard.writeText(text)
      .then(() => this.toast('已复制 ' + (this.logs || []).length + ' 条日志'))
      .catch(() => this.toast('复制失败，浏览器不允许访问剪贴板', 'fail'));
  },

  async loadSystemInfo() {
    try {
      const info = await this.api('/api/v1/system/info');
      const s = info.library || {};
      const rows = [
        ['版本', 'v' + info.version],
        ['构建', info.build],
        ['音乐目录', info.musicDir],
        ['曲目数', String(s.tracks ?? 0)],
        ['最近扫描', s.lastScanAt ? new Date(s.lastScanAt).toLocaleString('zh-CN') : '未扫描'],
      ];
      document.getElementById('sys-info').innerHTML = rows
        .map(([k, v]) => `<div class="r"><span>${k}</span><span>${esc(String(v))}</span></div>`).join('');
    } catch (err) {
      this.toast(err.message, 'fail');
    }
  },
};

function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, (c) => (
    { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]
  ));
}

// 自动登录
(async function boot() {
  if (App.token) {
    try {
      await App.api('/api/v1/library/stats');
      App.enter();
      return;
    } catch { App.logout(); }
  }
  document.getElementById('login').classList.remove('hidden');
})();
