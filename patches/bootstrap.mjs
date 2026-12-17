// 内置服务的启动垫片（bootstrap）。
//
// nodejs-mobile 编出来的 libnode 没有编 ICU：Intl 是 undefined，
// 而项目里 shanxi / xinjiang 两个抓取模块要用 Intl.DateTimeFormat 取「上海时区的年月日」。
// 这里补一个只做年月日的最小实现，其余行为与线上服务器一致。
// String.prototype.normalize 在这个构建里存在但为空实现，对台名归一化影响可忽略。
//
// 这个文件由 scripts/sync-upstream.sh 复制进 third_party/iptv-project 并作为 node 入口，
// 不改上游 app.js 一行——它最后 await import 上游入口，载荷与线上服务器一致。
// 若改动了启动参数而没同步改这里，垫片会悄悄失效（历史上前端就踩过：args 写的是 app.js）。

// —— 抓源进度上报 ——
//
// 冷启动一轮抓源要 100～200 秒，界面上只有「启动中…」时，用户分不清是在抓源、卡死、
// 还是根本起不来。上游的进度其实都打在 stdout 的日志行里
// （`开始更新电视频道...（启动模式）` / `更新外部源: xx` / `分组:xx 更新完成！` / `电视频道更新耗时: N秒`），
// 而 nodejs-mobile 把 stdout 直接送进 logcat，UI 进程读不到、也不该去读。
//
// 这里在 JS 层掐一道 stdout/stderr：只按已知里程碑翻译成几个字段，原子落盘到
// 数据目录的 node-progress.txt（tmp + rename，避免 UI 读到半截）。上游 app.js 一行不改，
// 上游哪天加了新日志也只是少一个粒度，不会出错。
{
  const fs = await import('node:fs')
  const pathMod = await import('node:path')

  const dataDir = process.env.mdataDir || process.env.DATA_DIR || process.cwd()
  const PROGRESS_FILE = pathMod.join(dataDir, 'node-progress.txt')
  const PROGRESS_TMP = PROGRESS_FILE + '.tmp'

  // 阶段只许往前：boot → fetch → build → ready。抓完列表后上游还会在后台重抓内置源、
  // 重新生成一次列表，那些日志不该把界面打回「抓源中」。
  const STAGE_ORDER = { boot: 0, fetch: 1, build: 2, ready: 3, fail: 9 }

  const state = {
    stage: 'boot',
    detail: '正在启动聚合服务',
    group: 0,          // 本轮已生成的分组数
    groupName: '',     // 最近一个分组名
    channels: 0,       // 最近一次汇总的频道数（只有部分日志带这个数）
    durationSec: 0,    // 最近一轮完整更新的耗时
    bootAt: Date.now(),// 本进程启动时间
    roundAt: Date.now(),// 本轮抓源开始时间
    stageAt: Date.now(),// 进入当前阶段的时间
    updatedAt: 0,
  }

  let dirty = true

  function flush() {
    if (!dirty) return
    dirty = false
    state.updatedAt = Date.now()
    const body = Object.keys(state)
      .map(key => `${key}=${String(state[key]).replace(/[\r\n]+/g, ' ')}\n`)
      .join('')
    try {
      fs.writeFileSync(PROGRESS_TMP, body)
      fs.renameSync(PROGRESS_TMP, PROGRESS_FILE)
    } catch {
      // 数据目录只读 / 盘满：进度上报失败绝不能影响服务本身
    }
  }
  flush()

  function apply(patch) {
    let changed = false
    for (const key of Object.keys(patch)) {
      if (state[key] !== patch[key]) {
        state[key] = patch[key]
        changed = true
      }
    }
    if (changed) {
      dirty = true
      flush()
    }
  }

  function enterStage(stage, detail) {
    if (stage !== 'fail' && STAGE_ORDER[stage] < STAGE_ORDER[state.stage]) {
      // 已到更后面的阶段：只更新 detail，不回退阶段
      if (state.detail !== detail) apply({ detail })
      return
    }
    if (state.stage === stage) {
      if (state.detail !== detail) apply({ detail })
      return
    }
    apply({ stage, detail, stageAt: Date.now() })
  }

  function beginRound(detail) {
    state.roundAt = Date.now()
    state.group = 0
    state.groupName = ''
    state.channels = 0
    enterStage('fetch', detail)
    dirty = true
    flush()
  }

  /** 一行日志 → 进度；只认里程碑，其它行原样放过 */
  function tap(rawLine) {
    const text = String(rawLine)
      .replace(/\u001b\[[0-9;]*m/g, '')  // 去掉颜色转义
      .trim()
    if (!text) return

    // 去掉上游加的时间戳前缀。别写成固定的 `[yyyy-MM-dd HH:mm:ss]`：这个构建里
    // utils/time.js 的毫秒分隔符是冒号（`[2026-12-09 23:44:41:090]`），按固定格式匹配
    // 会一条都匹配不上，进度永远停在 boot。
    return tapText(text.replace(/^\[[^\]]*\]\s*/, ''))
  }

  function tapText(text) {
    if (!text) return
    let m

    // 启动模式整轮开始（蓝字，带后缀）——这是最长的抓源阶段
    if (text.startsWith('开始更新电视频道...（启动模式）')) {
      beginRound('抓取直播源')
      return
    }

    // 蓝字无后缀那条是「生成播放列表」阶段的开始（在 interface.txt.bak 打开之后）。
    // 首份列表出来之后上游还会在后台重生成一次，那时阶段已经是 ready，只换个说法。
    if (/^开始更新电视频道\.\.\.$/.test(text)) {
      const alreadyReady = STAGE_ORDER[state.stage] >= STAGE_ORDER.ready
      if (!alreadyReady) {
        state.group = 0
        state.groupName = ''
      }
      enterStage('build', alreadyReady ? '后台更新播放列表' : '生成播放列表')
      dirty = true
      flush()
      return
    }

    if (text.includes('重新生成播放列表')) {
      enterStage(state.stage, '后台更新播放列表')
      return
    }

    if (text.startsWith('启动模式：检查需要更新的外部源')) {
      enterStage('fetch', '检查需要更新的外部源')
      return
    }
    if (text.startsWith('启动模式：后台抓取')) {
      // 首份列表已经出来了，这一步是后台补抓，只更新说明不回退阶段
      apply({ detail: '后台补抓内置源' })
      return
    }
    if ((m = text.match(/^更新外部源:\s*(.+?)\s*$/))) {
      enterStage('fetch', `抓取 ${m[1]}`)
      return
    }
    if ((m = text.match(/^抓取模块\s*(.+?)\s*更新中/))) {
      enterStage('fetch', `抓取模块 ${m[1]}`)
      return
    }
    if (text.startsWith('电视频道-获取成功')) {
      enterStage('build', '整理频道与台标')
      return
    }
    // 生成阶段里「分组:X 更新完成」之前是逐频道的节目单请求，每个台几秒，能持续一两分钟。
    // 不认这一条的话，界面会在 group=0 上停很久，看着像卡住。
    if (text.startsWith('咪咕取流') || text.startsWith('节目单')) {
      if (state.stage === 'build' && state.group === 0) {
        apply({ detail: '批量获取节目单' })
      }
      return
    }
    if ((m = text.match(/^分组:(.+?)\s*更新完成！/))) {
      state.group += 1
      apply({ groupName: m[1], detail: `生成分组 ${state.group}：${m[1]}` })
      return
    }
    if ((m = text.match(/已重新生成 (\d+) 个分组、(\d+) 个频道/))) {
      apply({
        group: Number(m[1]),
        channels: Number(m[2]),
        detail: `重生成 ${m[1]} 个分组、${m[2]} 个频道`,
      })
      return
    }
    if (text.startsWith('电视频道更新完成！')) {
      enterStage('ready', '播放列表已生成')
      return
    }
    if ((m = text.match(/^电视频道更新耗时:\s*([\d.]+)\s*秒/))) {
      apply({ durationSec: Math.round(Number(m[1])) })
      return
    }
    if (text.startsWith('本地地址:')) {
      enterStage('ready', '聚合服务已就绪')
      return
    }
    if (text === '更新失败') {
      enterStage('fail', '抓源失败，详见运行日志')
    }
  }

  function hook(stream) {
    if (!stream || typeof stream.write !== 'function') return
    const original = stream.write.bind(stream)
    stream.write = function patchedWrite(chunk, encoding, callback) {
      try {
        const text = typeof chunk === 'string'
          ? chunk
          : (chunk && typeof chunk.length === 'number' ? chunk.toString('utf8') : '')
        // 一次写入可能带多行（也可能被拆成半行），逐行判断；半行匹配不上就自然忽略，
        // 进度只是辅助信息，漏一条不影响服务
        for (const line of text.split('\n')) tap(line)
      } catch {
        // 上报逻辑自身出错绝不能污染被 hook 的写入
      }
      return original(chunk, encoding, callback)
    }
  }

  hook(process.stdout)
  hook(process.stderr)
}

// —— 运行时能力自检：装机后 logcat 里 grep [compat] 即可确认本垫片是否真的接上了 ——
{
  const hasIntl = typeof globalThis.Intl !== 'undefined'
  let unicodeProp = false
  try {
    // libnode 无 ICU 时 V8 会在编译期就抛 SyntaxError，所以必须在这里 try
    new RegExp('\\p{L}', 'u')
    unicodeProp = true
  } catch {
    unicodeProp = false
  }
  console.log(`[compat] bootstrap 已接管入口 Intl=${hasIntl} unicodePropertyEscape=${unicodeProp}`)
}

if (typeof globalThis.Intl === 'undefined') {
  const ZONE_OFFSET_MINUTES = {
    'Asia/Shanghai': 480,
    'Asia/Urumqi': 480,
    'Asia/Hong_Kong': 480,
    UTC: 0,
    'Etc/UTC': 0,
  }
  const pad2 = (value) => String(value).padStart(2, '0')

  class DateTimeFormat {
    constructor(locale, options = {}) {
      this.locale = locale || 'en-CA'
      this.options = options
    }

    formatToParts(date = new Date()) {
      const zone = this.options.timeZone
      const offsetMinutes = Object.prototype.hasOwnProperty.call(ZONE_OFFSET_MINUTES, zone)
        ? ZONE_OFFSET_MINUTES[zone]
        : -new Date().getTimezoneOffset()
      const shifted = new Date(new Date(date).getTime() + offsetMinutes * 60_000)
      return [
        { type: 'year', value: String(shifted.getUTCFullYear()) },
        { type: 'literal', value: '-' },
        { type: 'month', value: pad2(shifted.getUTCMonth() + 1) },
        { type: 'literal', value: '-' },
        { type: 'day', value: pad2(shifted.getUTCDate()) },
      ]
    }

    format(date = new Date()) {
      return this.formatToParts(date).map((part) => part.value).join('')
    }

    resolvedOptions() {
      return {
        locale: this.locale,
        timeZone: this.options.timeZone || 'UTC',
        ...this.options,
      }
    }
  }

  globalThis.Intl = { DateTimeFormat }
  console.log('[compat] 运行时无 ICU，已注入最小 Intl.DateTimeFormat 实现')
}

// 同一份构建里 TextDecoder 只走 UTF-8 快路径，且不接受 fatal 选项：
// jlntv / nmtv / liaoning 三个模块要解自己解密出来的 UTF-8 字节，
// utils/externalSources.js 则靠 fatal 抛错来判定「不是 UTF-8、回退 GBK」。
// 直接崩会让整个抓取模块失败，所以这里自己实现一个兼容层：
//   - fatal 语义用 buffer.isUtf8() 手写兑现，非 UTF-8 仍然抛错，嗅探逻辑不变；
//   - gbk / gb18030 / big5 这类要 ICU 的编码退回有损 UTF-8，宁可乱码也不抛。
if (typeof globalThis.TextDecoder === 'function') {
  const { createRequire } = await import('node:module')
  const nodeRequire = createRequire(import.meta.url)
  let isUtf8 = null
  try {
    isUtf8 = nodeRequire('node:buffer').isUtf8 || null
  } catch {
    isUtf8 = null
  }

  const NativeTextDecoder = globalThis.TextDecoder
  let fatalSupported = true
  try {
    new NativeTextDecoder('utf-8', { fatal: true })
  } catch {
    fatalSupported = false
  }

  const toBytes = (input) => {
    if (input instanceof Uint8Array) return input
    if (input instanceof ArrayBuffer) return new Uint8Array(input)
    if (ArrayBuffer.isView(input)) return new Uint8Array(input.buffer, input.byteOffset, input.byteLength)
    return new Uint8Array(0)
  }

  class CompatTextDecoder {
    constructor(label = 'utf-8', options = {}) {
      const opts = { ...options }
      const wantFatal = opts.fatal === true
      // 自己能兑现 fatal 就不传给底层；底层支持就照旧传下去
      if (!fatalSupported || (wantFatal && isUtf8)) delete opts.fatal

      const normalized = String(label).toLowerCase()
      this.bigEndian = normalized === 'utf-16be' || normalized === 'utf16be'
      this.fatalUtf8 = wantFatal && (normalized === 'utf-8' || normalized === 'utf8') && !!isUtf8
      this.streaming = false
      try {
        this.inner = new NativeTextDecoder(this.bigEndian ? 'utf-16le' : label, opts)
      } catch {
        // gbk / gb18030 / big5 等需要 ICU 的编码：退化成有损 UTF-8
        this.inner = new NativeTextDecoder('utf-8', opts)
      }
      this.encoding = this.inner.encoding
    }

    decode(input, options) {
      if (input === undefined || input === null) return ''
      let bytes = toBytes(input)
      if (this.bigEndian) {
        const swapped = new Uint8Array(bytes.length - (bytes.length % 2))
        for (let i = 0; i + 1 < bytes.length; i += 2) {
          swapped[i] = bytes[i + 1]
          swapped[i + 1] = bytes[i]
        }
        bytes = swapped
      }
      if (this.fatalUtf8 && !isUtf8(bytes)) {
        throw new TypeError('The encoded data was not valid for encoding utf-8')
      }
      return this.inner.decode(bytes, options)
    }
  }

  globalThis.TextDecoder = CompatTextDecoder
  if (!fatalSupported) {
    console.log('[compat] TextDecoder 无 fatal 支持，已注入兼容实现（fatal 语义自实现，GBK 降级为有损 UTF-8）')
  }
}

await import('./app.js')
