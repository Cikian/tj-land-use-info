/**
 * 查询统计页「下方面板（结果表）」：能不能滚、能不能翻页（真实浏览器 / CDP）
 * ----------------------------------------------------------------------------
 * 这个脚本守的是一条已经被踩过两次的坑（AGENTS.md §3.18 末尾）：
 * 结果面板没有铺满底抽屉的槽位时，面板退回**内容高度**，于是
 *   · 表格 20 行全展开 → 内部滚动区没有可滚空间（滚轮不动、没有滚动条）
 *   · 分页条被抽屉的 overflow:hidden 裁在可视区外（看不见、点不到）
 * 浏览器控制台一点报错都没有，所以只能靠量几何来判断。
 *
 * 三个判据（每个页签都跑一遍）：
 *   ① 面板 rect == 槽位 rect（面板确实铺满了）
 *   ② 表格滚动区 scrollHeight > clientHeight，且 scrollTop 能被改成非 0
 *   ③ 分页条落在抽屉框内、点第 2 页能真的翻过去
 * 外加：收起 → 展开底抽屉后尺寸自愈（不是「展开后还是内容高度」）。
 *
 * 用法（先起 dev server + 后端；本机大屏端是 3001 / 3000，3000 常被别处占用）：
 *   node perf/verify-query-dock.js http://localhost:3001
 *   node perf/verify-query-dock.js http://localhost:3001 land,facility
 *
 * ⚠ 路由是 `/screen?menu=query&tab=xxx`，**不是** `/screen/query`：
 *   后者没有注册路由，会被通配符 `*` 重定向回首页（hash 变成 `#/?tab=xxx`），
 *   脚本还在一堆「找不到元素」里打转。
 */
const { spawn } = require('child_process')
const http = require('http')
const os = require('os')
const WebSocket = require('ws')

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const BASE = process.argv[2] || 'http://localhost:3001'
const TABS = (process.argv[3] || 'land,facility,advanced,warning').split(',').map((s) => s.trim()).filter(Boolean)
const USERNAME = process.env.PERF_USER || 'admin'
const PASSWORD = process.env.PERF_PWD || '123456'
const USER_DATA = os.tmpdir() + '\\edge-verify-query-dock-' + Date.now()
const PORT = 13400 + Math.floor(Math.random() * 400)

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

function httpGet (p) {
  return new Promise((resolve, reject) => {
    http.get({ host: '127.0.0.1', port: PORT, path: p }, (res) => {
      let d = ''
      res.on('data', (c) => (d += c))
      res.on('end', () => resolve(d))
    }).on('error', reject)
  })
}

async function waitForCDP (timeoutMs) {
  const t0 = Date.now()
  while (Date.now() - t0 < timeoutMs) {
    try { const v = await httpGet('/json/version'); if (v) return JSON.parse(v) } catch (e) { /* 还没起来 */ }
    await sleep(300)
  }
  throw new Error('CDP endpoint never came up')
}

class CDP {
  constructor (ws) {
    this.ws = ws
    this.id = 0
    this.pending = new Map()
    this.handlers = []
    ws.on('message', (raw) => {
      const msg = JSON.parse(raw)
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id)
        this.pending.delete(msg.id)
        msg.error ? reject(new Error(JSON.stringify(msg.error))) : resolve(msg.result)
      } else if (msg.method) this.handlers.forEach((h) => h(msg))
    })
  }

  on (fn) { this.handlers.push(fn) }

  send (method, params = {}) {
    const id = ++this.id
    this.ws.send(JSON.stringify({ id, method, params }))
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject })
      setTimeout(() => { if (this.pending.has(id)) { this.pending.delete(id); reject(new Error('timeout: ' + method)) } }, 180000)
    })
  }

  async evalJs (expression, awaitPromise = false) {
    const r = await this.send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise })
    if (r.exceptionDetails) {
      return { __error: (r.exceptionDetails.exception && r.exceptionDetails.exception.description) || r.exceptionDetails.text }
    }
    return r.result.value
  }
}

let pass = 0
let fail = 0

function check (ok, label, detail) {
  if (ok) { pass++; console.log('  ✓ ' + label + (detail ? '  —— ' + detail : '')) } else { fail++; console.log('  ✗ ' + label + (detail ? '  —— ' + detail : '')) }
}

/** 单个页签的全部检查 */
async function verifyTab (cdp, tab) {
  const route = '/screen?menu=query&tab=' + tab
  console.log('\n### ' + tab + '  ' + route)
  // 整页加载：views/screen/index.vue 只在 data() 里读一次路由，改 hash 不会重建组件
  await cdp.send('Page.navigate', { url: 'about:blank' })
  await sleep(500)
  await cdp.send('Page.navigate', { url: BASE + '/#' + route })
  await sleep(14000)

  const geo = await cdp.evalJs(`(() => {
    const rect = (sel) => {
      const el = document.querySelector(sel)
      if (!el) return null
      const r = el.getBoundingClientRect()
      return { top: +r.top.toFixed(1), bottom: +r.bottom.toFixed(1), w: +r.width.toFixed(1), h: +r.height.toFixed(1), pos: getComputedStyle(el).position }
    }
    const scroller = document.querySelector('.query-split__dock .screen-data-table__scroll')
    const pager = document.querySelector('.query-split__dock .screen-pagination')
    return JSON.stringify({
      hash: location.hash,
      dock: rect('.query-split__dock'),
      slot: rect('.query-split__dock-slot'),
      panel: rect('.query-split__dock .screen-panel'),
      foot: rect('.query-split__dock .screen-panel__foot'),
      pager: rect('.query-split__dock .screen-pagination'),
      scroller: scroller ? { scrollH: scroller.scrollHeight, clientH: scroller.clientHeight } : null,
      rows: document.querySelectorAll('.query-split__dock .screen-data-table tbody tr').length
    })
  })()`)
  const g = typeof geo === 'string' ? JSON.parse(geo) : geo
  if (!g || !g.dock) {
    check(false, '查询统计页打开（找到底抽屉）', JSON.stringify(g).slice(0, 160))
    return
  }
  check(true, '页面打开', 'hash=' + g.hash + '  表格行 ' + g.rows)

  // ① 面板铺满槽位
  const same = g.panel && g.slot &&
    Math.abs(g.panel.h - g.slot.h) < 1 && Math.abs(g.panel.w - g.slot.w) < 1
  check(same, '面板 rect == 槽位 rect（不是内容高度）',
    g.panel ? `槽位 ${g.slot.w}×${g.slot.h} / 面板 ${g.panel.w}×${g.panel.h}` : '缺槽位或面板')
  check(g.panel && g.panel.pos === 'absolute', '面板是绝对定位铺满（position: absolute）', g.panel && g.panel.pos)

  // ② 表格能滚
  const scroll = await cdp.evalJs(`(() => {
    const el = document.querySelector('.query-split__dock .screen-data-table__scroll')
    if (!el) return JSON.stringify({ ok: false, reason: 'NO_SCROLLER', empty: true })
    const rows = document.querySelectorAll('.query-split__dock .screen-data-table tbody tr').length
    const empty = rows <= 1 && !!document.querySelector('.query-split__dock .screen-data-table tbody tr.is-empty')
    el.scrollTop = 200
    const after = el.scrollTop
    el.scrollTop = 0
    return JSON.stringify({ ok: after > 0, empty: empty, after: after, scrollH: el.scrollHeight, clientH: el.clientHeight })
  })()`)
  const s = typeof scroll === 'string' ? JSON.parse(scroll) : scroll
  if (s.empty) {
    // 空结果表（预警页签没算过 / 没数据）本来就没有可滚内容，不算失败
    console.log('  · 该页签结果为空，跳过滚动检查  —— clientH=' + s.clientH + ' scrollH=' + s.scrollH)
  } else {
    check(s.ok, '表格内部滚动区可滚（20 行不再全铺开）', `clientH=${s.clientH} scrollH=${s.scrollH} scrollTop 200→${s.after}`)
  }

  // ③ 分页条在抽屉框内、且能翻页
  const pager = await cdp.evalJs(`(() => {
    const dock = document.querySelector('.query-split__dock')
    const pager = document.querySelector('.query-split__dock .screen-pagination')
    if (!dock || !pager) return JSON.stringify({ present: false })
    const d = dock.getBoundingClientRect()
    const p = pager.getBoundingClientRect()
    const pageTwo = Array.from(pager.querySelectorAll('button')).find(b => String(b.textContent).trim() === '2')
    let clicked = false
    if (pageTwo) {
      const r = pageTwo.getBoundingClientRect()
      const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
      clicked = !!hit && (pageTwo === hit || pageTwo.contains(hit))
      pageTwo.click()
    }
    return JSON.stringify({ present: true, inside: p.bottom <= d.bottom + 0.5, tolerance: +(p.bottom - d.bottom).toFixed(1), hasPage2: !!pageTwo, clicked: clicked })
  })()`)
  const pg = typeof pager === 'string' ? JSON.parse(pager) : pager
  if (!pg.present) {
    // 空结果表时 ScreenPagination 自己不渲染（total=0），不算失败
    console.log('  · 该页签当前没有分页条（结果 0 条），跳过翻页检查')
  } else {
    check(pg.inside, '分页条落在抽屉框内（没被 overflow 裁掉）', '相对抽屉底沿 ' + pg.tolerance + 'px')
    await sleep(2500)
    const after = await cdp.evalJs(`(() => {
      const a = document.querySelector('.query-split__dock .screen-pagination__btn.is-active')
      const t = document.querySelector('.query-split__dock .screen-pagination__total')
      return JSON.stringify({ page: a ? a.textContent.trim() : null, total: t ? t.textContent.replace(/\\s+/g, ' ').trim() : null })
    })()`)
    const a = typeof after === 'string' ? JSON.parse(after) : after
    if (pg.hasPage2) {
      check(pg.clicked && a.page === '2', '点第 2 页真的翻过去了', 'activePage=' + a.page + ' ' + a.total)
    } else {
      console.log('  · 只有一页，跳过翻页检查')
    }
  }

  // 收起 → 展开，尺寸要自愈（不能停在上一次的 0 / 内容高度）
  await cdp.evalJs(`(() => { const b = document.querySelector('.query-split__dock .screen-bottom-dock__toggle'); if (b) b.click(); return !!b })()`)
  await sleep(1200)
  await cdp.evalJs(`(() => { const b = document.querySelector('.query-split__dock .screen-bottom-dock__toggle'); if (b) b.click(); return !!b })()`)
  await sleep(1200)
  const healed = await cdp.evalJs(`(() => {
    const slot = document.querySelector('.query-split__dock-slot')
    const panel = document.querySelector('.query-split__dock .screen-panel')
    if (!slot || !panel) return JSON.stringify({ ok: false })
    const s = slot.getBoundingClientRect()
    const p = panel.getBoundingClientRect()
    return JSON.stringify({ ok: Math.abs(p.height - s.height) < 1, slotH: +s.height.toFixed(1), panelH: +p.height.toFixed(1) })
  })()`)
  const h = typeof healed === 'string' ? JSON.parse(healed) : healed
  check(h.ok, '收起后再展开，面板高度自愈', `槽位 ${h.slotH} / 面板 ${h.panelH}`)
}

;(async () => {
  const edge = spawn(EDGE, [
    '--headless=new', '--remote-debugging-port=' + PORT, '--user-data-dir=' + USER_DATA,
    '--no-first-run', '--no-default-browser-check', '--disable-extensions',
    '--window-size=1920,1080', 'about:blank'
  ], { stdio: 'ignore' })

  let ws
  try {
    await waitForCDP(40000)
    const list = JSON.parse(await httpGet('/json/list'))
    const page = list.find((t) => t.type === 'page')
    ws = new WebSocket(page.webSocketDebuggerUrl, { perMessageDeflate: false, maxPayload: 256 * 1024 * 1024 })
    await new Promise((resolve, reject) => { ws.on('open', resolve); ws.on('error', reject) })
    const cdp = new CDP(ws)

    const errs = []
    cdp.on((msg) => {
      if (msg.method === 'Runtime.exceptionThrown') {
        const d = msg.params.exceptionDetails
        const stack = ((d.stackTrace && d.stackTrace.callFrames) || []).slice(0, 3)
          .map((f) => (f.functionName || '?') + '@' + String(f.url || '').replace(BASE, '') + ':' + f.lineNumber).join(' ← ')
        errs.push('exception: ' + (((d.exception || {}).description || d.text || '') + ' ' + stack).slice(0, 400))
      } else if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
        const stack = (msg.params.stackTrace && msg.params.stackTrace.callFrames || []).slice(0, 3)
          .map((f) => (f.functionName || '?') + '@' + String(f.url || '').replace(BASE, '') + ':' + f.lineNumber).join(' ← ')
        errs.push('console.error: ' + (msg.params.args.map((a) => String(a.value || a.description || '')).join(' ') + ' ' + stack).slice(0, 400))
      }
    })
    await cdp.send('Runtime.enable')
    await cdp.send('Page.enable')

    // ---------------- 登录 ----------------
    console.log('### 登录 ' + BASE + '  （账号 ' + USERNAME + '）')
    await cdp.send('Page.navigate', { url: BASE + '/#/user/login' })
    let filled = 'NO_INPUTS'
    for (let i = 0; i < 90; i++) {
      await sleep(1000)
      filled = await cdp.evalJs(`(() => {
        const inputs = Array.from(document.querySelectorAll('input'))
        const u = inputs.find(i => i.type !== 'password')
        const p = inputs.find(i => i.type === 'password')
        if (!u || !p) return 'NO_INPUTS'
        const setVal = (el, v) => { el.value = v; el.dispatchEvent(new Event('input', { bubbles: true })); el.dispatchEvent(new Event('change', { bubbles: true })) }
        setVal(u, ${JSON.stringify(USERNAME)}); setVal(p, ${JSON.stringify(PASSWORD)})
        return 'FILLED'
      })()`)
      if (filled === 'FILLED') break
    }
    check(filled === 'FILLED', '登录表单已填（账号 / 口令）', filled)
    await sleep(400)
    await cdp.evalJs(`(() => {
      const norm = (t) => String(t || '').replace(/\\s/g, '')
      const b = Array.from(document.querySelectorAll('button')).find(x => norm(x.textContent) === '登录')
      if (b) b.click()
      return !!b
    })()`)
    let loggedIn = false
    for (let i = 0; i < 45; i++) {
      await sleep(1000)
      const st = await cdp.evalJs(`(() => {
        const norm = (t) => String(t || '').replace(/\\s/g, '')
        const ok = Array.from(document.querySelectorAll('.ant-modal button')).find(b => norm(b.textContent) === '确认')
        if (ok) ok.click()
        return location.hash
      })()`)
      if (st && String(st).indexOf('login') === -1) { loggedIn = true; break }
    }
    check(loggedIn, '登录成功（否则后面的数字都是登录页的）')
    if (!loggedIn) {
      console.log('  页面报错: ' + JSON.stringify(errs.slice(0, 4)))
      throw new Error('登录失败')
    }

    for (const tab of TABS) {
      await verifyTab(cdp, tab)
    }

    console.log('\n### 页面异常')
    /*
     * 只把「和本页版式有关」的报错算失败。
     * 环境里本来就有两条无关噪音（2026-12-02 实测，改版式之前就有）：
     *   · `You have to install axios` —— main.js:100 写成 `Vue.use(VueAxios, router)`，
     *     把 router 当成 axios 实例传了（vue-axios 打日志后直接 return）。
     *     与查询统计无关，属另一处待清理的旧账。
     *   · `Uncaught (in promise)` —— 中台（4548）/ 业务后端的个别请求 reject 没被 catch。
     * 布局类报错（含面板 / 表格 / 槽位相关文件）则一定是回归，照实算失败。
     */
    const RELATED = /QuerySplitLayout|QueryResultPanel|WarningResultPanel|StatQueryView|AdvancedQueryView|WarningQueryView|screen-data-table|screen-panel|screen-bottom-dock/i
    const related = errs.filter((e) => RELATED.test(e))
    const ambient = errs.filter((e) => !RELATED.test(e))
    check(related.length === 0, '无与结果面板 / 表格相关的未捕获异常', related.length ? related.slice(0, 3).join(' | ') : '0 条')
    if (ambient.length) {
      console.log('  · 环境既有噪音 ' + ambient.length + ' 条（与本页版式无关，不算失败）：')
      ambient.slice(0, 3).forEach((e) => console.log('      - ' + e.slice(0, 160)))
    }
  } catch (e) {
    check(false, '脚本执行完成', e && e.message)
  } finally {
    try { ws && ws.close() } catch (e) { /* ignore */ }
    try { edge.kill() } catch (e) { /* ignore */ }
  }

  console.log('\n=== ' + pass + '/' + (pass + fail) + ' 条通过 ===')
  if (fail) process.exitCode = 1
})()
