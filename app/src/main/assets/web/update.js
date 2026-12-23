/* ==========================================================================
   update.js — 「我的 → 检查更新」页面交互
   这是应用里唯一按需联网的入口：只有用户点击「检查更新」按钮时，
   才通过原生桥向 GitHub 公共接口查询最新正式版本；其余功能不联网。
   ========================================================================== */
const UpdateUI = (() => {
  const $ = id => document.getElementById(id);
  const esc = value => (typeof escapeText === 'function'
    ? escapeText(value)
    : String(value == null ? '' : value).replace(/[&<>"']/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch])));
  const REPO = 'https://github.com/qiqi2333333/qizhang-ledger';
  const QQ_GROUP = '1036082014';
  const ALLOWED = /^https:\/\/github\.com\/qiqi2333333\/qizhang-ledger(\/|$)/;
  let returnFocus = null;
  let checking = false;
  let lastResult = null;
  let currentVersion = '';

  function readVersion() {
    try {
      const bridge = window.LedgerNative;
      if (bridge && bridge.appVersion) {
        const info = JSON.parse(bridge.appVersion());
        if (info && info.ok && info.version) { currentVersion = String(info.version); return; }
      }
    } catch (_) { /* ignore */ }
    if (!currentVersion) currentVersion = '';
  }

  const displayVersion = value => {
    const text = String(value || '').trim();
    if (!text) return '未知版本';
    return /^v/i.test(text) ? text : `v${text}`;
  };

  function renderHeader() {
    const el = $('update-current');
    if (el) el.textContent = currentVersion ? displayVersion(currentVersion) : '开发预览';
    const sub = $('update-current-sub');
    if (sub) sub.textContent = currentVersion
      ? `本地离线记账 · 仅点击「检查更新」时联网 · versionCode ${lastCode || '—'}`
      : '浏览器预览不联网，请在 Android 应用中使用';
  }

  let lastCode = '';
  function readVersionInfo() {
    currentVersion = '';
    lastCode = '';
    try {
      const bridge = window.LedgerNative;
      if (bridge && bridge.appVersion) {
        const info = JSON.parse(bridge.appVersion());
        if (info && info.ok && info.version) {
          currentVersion = String(info.version);
          lastCode = info.code != null ? String(info.code) : '';
        }
      }
    } catch (_) { /* ignore */ }
  }

  function setStatus(text, error) {
    const status = $('update-status');
    if (!status) return;
    status.textContent = text || '';
    status.classList.toggle('error', !!error);
  }

  function setBusy(busy) {
    checking = busy;
    const btn = $('update-check'), label = $('update-check-label');
    if (btn) { btn.disabled = busy; btn.classList.toggle('busy', busy); }
    if (label) label.textContent = busy ? '正在检查…' : '检查更新';
  }

  function formatSize(bytes) {
    const value = Number(bytes);
    if (!Number.isFinite(value) || value <= 0) return '';
    if (value >= 1024 * 1024) return `${(value / 1024 / 1024).toFixed(1)} MB`;
    return `${Math.max(1, Math.round(value / 1024))} KB`;
  }

  function formatDate(iso) {
    const text = String(iso || '');
    return /^\d{4}-\d{2}-\d{2}/.test(text) ? text.slice(0, 10) : '';
  }

  function formatNotes(raw) {
    const text = String(raw || '').replace(/\r\n/g, '\n').trim();
    if (!text) return '';
    return esc(text)
      .replace(/^#{1,6}\s*(.+)$/gm, '<b>$1</b>')
      .replace(/\*\*([^*\n]+)\*\*/g, '<b>$1</b>')
      .replace(/`([^`\n]+)`/g, '<code>$1</code>');
  }

  function openUrl(url) {
    const clean = String(url || '').trim();
    if (!ALLOWED.test(clean)) { if (typeof notify === 'function') notify('仅支持打开柒账项目页面'); return; }
    try {
      const bridge = window.LedgerNative;
      if (bridge && bridge.openExternal) {
        const res = JSON.parse(bridge.openExternal(clean));
        if (!res.ok && typeof notify === 'function') notify(res.error || '无法打开链接');
      } else {
        window.open(clean, '_blank', 'noopener');
      }
    } catch (_) {
      if (typeof notify === 'function') notify('无法打开链接');
    }
  }

  function openQQ() {
    try {
      const bridge = window.LedgerNative;
      if (bridge && bridge.openQQGroup) {
        const res = JSON.parse(bridge.openQQGroup());
        if (!res.ok && typeof notify === 'function') notify(res.error || '无法打开 QQ 群');
        return;
      }
    } catch (_) { /* fall through to copy */ }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(QQ_GROUP)
        .then(() => { if (typeof notify === 'function') notify(`QQ 群号 ${QQ_GROUP} 已复制，可在 QQ 中搜索加入`); })
        .catch(() => { if (typeof notify === 'function') notify(`QQ 群号：${QQ_GROUP}`); });
    } else if (typeof notify === 'function') {
      notify(`QQ 群号：${QQ_GROUP}`);
    }
  }

  function bindResult(box) {
    box.querySelectorAll('[data-update-url]').forEach(button => {
      button.onclick = () => openUrl(button.dataset.updateUrl);
    });
    box.querySelectorAll('[data-update-retry]').forEach(button => {
      button.onclick = check;
    });
  }

  function renderResult(result) {
    lastResult = result || null;
    const box = $('update-result');
    if (!box) return;
    if (!result) { box.hidden = true; box.innerHTML = ''; return; }
    box.hidden = false;
    if (!result.ok) {
      box.innerHTML = `<div class="update-result-card">
        <div class="update-result-title"><i class="fa-solid fa-question-circle"></i><b>暂时无法核对版本</b></div>
        <p class="update-result-meta">${esc(result.error || '检查更新失败，请稍后重试')}</p>
        <div class="update-actions">
          <button class="update-action primary" type="button" data-update-retry="1"><i class="fa-solid fa-arrows-rotate"></i>重新检查</button>
          <button class="update-action" type="button" data-update-url="${esc(REPO + '/releases')}"><i class="fa-solid fa-earth-asia"></i>直接前往 GitHub Releases</button>
        </div>
      </div>`;
    } else if (result.hasUpdate) {
      const assets = (Array.isArray(result.assets) ? result.assets : []).filter(item => /\.apk$/i.test(item.name || ''));
      const notes = formatNotes(result.notes);
      const shortAsset = name => {
        const text = String(name || '');
        if (/arm64-v8a/i.test(text)) return 'arm64-v8a';
        if (/x86_64/i.test(text)) return 'x86_64';
        return text;
      };
      const assetButtons = assets.map(item => {
        const size = formatSize(item.size);
        return `<button class="update-action" type="button" title="${esc(item.name)}" data-update-url="${esc(item.downloadUrl)}"><i class="fa-solid fa-file-arrow-down"></i>下载 ${esc(shortAsset(item.name))}${size ? `（${esc(size)}）` : ''}</button>`;
      }).join('');
      box.innerHTML = `<div class="update-result-card new">
        <div class="update-result-title"><i class="fa-solid fa-arrows-rotate"></i><b>发现新版本 ${esc(displayVersion(result.latestVersion))}</b></div>
        <p class="update-result-meta">当前 ${esc(displayVersion(result.currentVersion))}${result.publishedAt ? ` · 发布于 ${esc(formatDate(result.publishedAt))}` : ''}</p>
        ${notes ? `<div class="update-notes">${notes}</div>` : '<p class="update-result-meta">本次发布未填写更新说明，可前往 GitHub Release 查看。</p>'}
        <div class="update-actions">
          ${assetButtons}
          <button class="update-action primary" type="button" data-update-url="${esc(result.htmlUrl || (REPO + '/releases'))}"><i class="fa-solid fa-earth-asia"></i>打开 GitHub Release 页面</button>
        </div>
      </div>`;
    } else if (result.compared < 0) {
      box.innerHTML = `<div class="update-result-card">
        <div class="update-result-title"><i class="fa-solid fa-tag"></i><b>当前版本高于 GitHub 正式版</b></div>
        <p class="update-result-meta">本机 ${esc(displayVersion(result.currentVersion))} 属于更新的测试或开发版本；GitHub 最新正式版为 ${esc(displayVersion(result.latestVersion))}。</p>
        <div class="update-actions">
          <button class="update-action" type="button" data-update-url="${esc(result.htmlUrl || (REPO + '/releases'))}"><i class="fa-solid fa-earth-asia"></i>查看 GitHub 正式版</button>
        </div>
      </div>`;
    } else {
      box.innerHTML = `<div class="update-result-card">
        <div class="update-result-title"><i class="fa-solid fa-check"></i><b>已是最新版本</b></div>
        <p class="update-result-meta">当前 ${esc(displayVersion(result.currentVersion))} 已是 GitHub 最新正式版${result.latestVersion ? `（${esc(displayVersion(result.latestVersion))}）` : ''}。</p>
        <div class="update-actions">
          <button class="update-action" type="button" data-update-url="${esc(result.htmlUrl || (REPO + '/releases'))}"><i class="fa-solid fa-earth-asia"></i>打开 GitHub Releases</button>
        </div>
      </div>`;
    }
    bindResult(box);
  }

  function check() {
    if (checking) return;
    setStatus('');
    const bridge = window.LedgerNative;
    if (!bridge || !bridge.checkUpdate) {
      renderResult({ ok: false, error: '浏览器预览无法联网检查，请在 Android 应用中使用' });
      setStatus('仅 Android 应用支持检查更新', true);
      return;
    }
    setBusy(true);
    setStatus('正在核对 GitHub 发布版本…');
    try {
      bridge.checkUpdate();
    } catch (_) {
      setBusy(false);
      setStatus('检查更新失败，请稍后重试', true);
    }
  }

  function onResult(payload) {
    let result = null;
    try { result = typeof payload === 'string' ? JSON.parse(payload) : payload; } catch (_) { result = { ok: false, error: '返回数据无法解析' }; }
    setBusy(false);
    if (!isOpen()) { lastResult = result; return; }
    if (result && result.ok) {
      const at = new Date(Number(result.checkedAt) || Date.now());
      const hh = String(at.getHours()).padStart(2, '0'), mm = String(at.getMinutes()).padStart(2, '0');
      setStatus(`上次检查 ${hh}:${mm} · 仅本次请求访问 GitHub`, false);
    } else {
      setStatus((result && result.error) || '检查更新失败，请稍后重试', true);
    }
    renderResult(result);
  }

  function open() {
    const page = $('update-page');
    if (!page) return;
    if (typeof closeSheet === 'function') closeSheet(false);
    readVersionInfo();
    renderHeader();
    returnFocus = document.activeElement;
    page.hidden = false;
    const scroll = $('update-scroll');
    if (scroll) scroll.scrollTop = 0;
    if (lastResult && lastResult.ok && lastResult.currentVersion !== currentVersion) lastResult = null;
    if (checking) {
      setBusy(true);
      setStatus('正在核对 GitHub 发布版本…');
      renderResult(lastResult);
    } else if (lastResult) {
      renderResult(lastResult);
      if (lastResult.ok) {
        const at = new Date(Number(lastResult.checkedAt) || Date.now());
        setStatus(`上次检查 ${String(at.getHours()).padStart(2, '0')}:${String(at.getMinutes()).padStart(2, '0')} · 仅本次请求访问 GitHub`, false);
      } else {
        setStatus(lastResult.error || '检查更新失败，请稍后重试', true);
      }
    } else {
      renderResult(null);
      setStatus('');
    }
    const back = $('update-back');
    if (back) back.focus({ preventScroll: true });
    if (typeof remember === 'function') remember();
  }

  function close() {
    const page = $('update-page');
    if (!page || page.hidden) return;
    page.hidden = true;
    const back = $('update-back');
    if (back) back.blur();
    if (returnFocus && typeof returnFocus.focus === 'function') returnFocus.focus({ preventScroll: true });
    returnFocus = null;
    if (typeof remember === 'function') remember();
  }

  function isOpen() {
    const page = $('update-page');
    return !!page && !page.hidden;
  }

  function bind() {
    const back = $('update-back');
    if (back) back.onclick = close;
    const btn = $('update-check');
    if (btn) btn.onclick = check;
    const qq = $('update-qq');
    if (qq) qq.onclick = openQQ;
    const github = $('update-github');
    if (github) github.onclick = () => openUrl(REPO);
    document.addEventListener('keydown', event => {
      if (event.key === 'Escape' && isOpen()) {
        event.preventDefault();
        close();
      }
    });
  }

  bind();
  return { open, close, isOpen, check, onResult, openUrl, openQQ };
})();
window.UpdateUI = UpdateUI;
