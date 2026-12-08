const app = document.getElementById('app')
console.log('[CF] app element:', app)

const REFRESH_INTERVAL_MS = 10_000

let refreshTimer = null
let currentAbort = null
let currentChart = null
let currentLanguageChart = null
let currentContestId = null
let lastSubmissionCount = null

/** Ошибка «контест не найден» (HTTP 404 от API): показываем осмысленное сообщение вместо общей ошибки загрузки. */
class NotFoundError extends Error {
    constructor(message) {
        super(message)
        this.name = 'NotFoundError'
    }
}

function destroyCharts() {
    if (currentChart)         { try { currentChart.destroy() }         catch (_) {} currentChart = null }
    if (currentLanguageChart) { try { currentLanguageChart.destroy() } catch (_) {} currentLanguageChart = null }
}

function cleanup() {
    if (refreshTimer) { clearTimeout(refreshTimer); refreshTimer = null }
    if (currentAbort) { try { currentAbort.abort() } catch (_) {} currentAbort = null }
    destroyCharts()
    currentContestId = null
    lastSubmissionCount = null
}

function route() {
    cleanup()
    const hash = location.hash || '#/'
    const userMatch = hash.match(/^#\/contest\/(\d+)\/user\/([^/]+)$/)
    const contestMatch = hash.match(/^#\/contest\/(\d+)$/)
    if (userMatch) {
        currentContestId = userMatch[1]
        loadUserCard(userMatch[1], decodeURIComponent(userMatch[2]))
    } else if (contestMatch) {
        currentContestId = contestMatch[1]
        loadContest(contestMatch[1], false)
    } else {
        renderHome()
    }
}
window.addEventListener('hashchange', route)
window.addEventListener('DOMContentLoaded', route)

function renderHome() {
    app.innerHTML = `
    <div class="home">
      <h1>CF Analysis</h1>
      <p class="muted">Аналитика контестов Codeforces: вердикты, языки, участники.</p>
      <form id="search-form" class="search-form">
        <input type="text" inputmode="numeric" id="contest-id"
               placeholder="ID контеста, например 551173" required>
        <button type="submit">Открыть</button>
      </form>
    </div>
  `
    document.getElementById('search-form').addEventListener('submit', (e) => {
        e.preventDefault()
        const id = document.getElementById('contest-id').value.trim()
        if (/^\d+$/.test(id)) location.hash = `#/contest/${id}`
    })
}

async function loadContest(id, silent) {
    if (currentAbort) { try { currentAbort.abort() } catch (_) {} }
    currentAbort = new AbortController()

    if (!silent) app.innerHTML = `<div class="loading">Загрузка контеста ${id}...</div>`

    try {
        console.log(`[CF] fetch /api/contests/${id}/summary silent=${silent}`)
        const res = await fetch(`/api/contests/${id}/summary`, { signal: currentAbort.signal })
        console.log(`[CF] response ${res.status}`)
        if (res.status === 404) {
            const err = await res.json().catch(() => null)
            throw new NotFoundError((err && err.error) || `Контест ${id} не найден`)
        }
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        const summary = await res.json()
        console.log(`[CF] parsed JSON: totalSubmissions=${summary?.totalSubmissions}`)

        if (currentContestId !== id) { console.log('[CF] contest changed, skip render'); return }
        if (silent && lastSubmissionCount === summary.totalSubmissions) { console.log('[CF] silent: no changes'); return }

        console.log('[CF] calling renderContestData')
        renderContestData(id, summary, silent)
        console.log('[CF] renderContestData done')
    } catch (e) {
        if (e.name === 'AbortError') return
        console.error('[CF] load failed:', e)
        if (!silent) {
            const message = e.name === 'NotFoundError' ? e.message : `Ошибка загрузки: ${e.message}`
            app.innerHTML = `<div class="contest"><a href="#/" class="back">← Назад</a>
        <div class="error">${escapeHtml(message)}</div></div>`
        }
    } finally {
        currentAbort = null
        if (currentContestId === id) {
            refreshTimer = setTimeout(() => loadContest(id, true), REFRESH_INTERVAL_MS)
        }
    }
}

// ---------- Карточка участника ----------

async function loadUserCard(id, handle) {
    if (currentAbort) { try { currentAbort.abort() } catch (_) {} }
    currentAbort = new AbortController()

    app.innerHTML = `<div class="loading">Загрузка участника ${escapeHtml(handle)}...</div>`

    try {
        const res = await fetch(`/api/contests/${id}/users/${encodeURIComponent(handle)}`, { signal: currentAbort.signal })
        if (res.status === 404) {
            const err = await res.json().catch(() => null)
            throw new NotFoundError((err && err.error) || `Участник ${handle} не найден`)
        }
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        const card = await res.json()
        if (currentContestId !== id) return
        renderUserCard(id, card)
    } catch (e) {
        if (e.name === 'AbortError') return
        console.error('[CF] user card load failed:', e)
        const message = e.name === 'NotFoundError' ? e.message : `Ошибка загрузки: ${e.message}`
        app.innerHTML = `<div class="contest"><a href="#/contest/${id}" class="back">← К контесту</a>
      <div class="error">${escapeHtml(message)}</div></div>`
    } finally {
        currentAbort = null
    }
}

/** Секунды от старта контеста → "ч:мм:сс". */
function formatClock(totalSeconds) {
    const s = Math.max(0, Number(totalSeconds))
    const h = Math.floor(s / 3600)
    const m = Math.floor((s % 3600) / 60)
    const sec = Math.floor(s % 60)
    return `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`
}

function verdictClass(v) {
    if (v === 'OK') return 'verdict-ok'
    if (v === 'SKIPPED' || v === 'TESTING') return 'verdict-other'
    return 'verdict-fail'
}

function renderUserCard(id, card) {
    const langsLine = Object.entries(card.languages || {})
        .sort((a, b) => b[1] - a[1])
        .map(([name, n]) => `${escapeHtml(name)} (${n})`)
        .join(', ')
    app.innerHTML = `
    <div class="contest">
      <a href="#/contest/${id}" class="back">← К контесту ${id}</a>
      <h1>${escapeHtml(card.handle)}</h1>
      <div class="stats">
        <div class="stat"><div class="stat-label">Решено</div><div class="stat-value">${card.solved}</div></div>
        <div class="stat"><div class="stat-label">Суммарный штраф</div><div class="stat-value">${card.totalPenalty != null ? card.totalPenalty.toFixed(1) : '—'}</div></div>
        <div class="stat"><div class="stat-label">Любимый язык</div><div class="stat-value">${escapeHtml(card.favoriteLanguage)}</div></div>
        <div class="stat"><div class="stat-label">Посылок</div><div class="stat-value">${card.totalSubmissions}</div></div>
      </div>
      <p class="muted">Языки: ${langsLine || '—'}</p>

      <section>
        <h2>Задачи</h2>
        <div class="table-wrap">
          <table>
            <thead><tr><th>#</th><th>Название</th><th>Попыток</th><th>Решена</th><th>С 1-й попытки</th><th>Время</th><th>Штраф</th></tr></thead>
            <tbody>
              ${card.problems.map(p => `
                <tr>
                  <td class="mono">${escapeHtml(p.index)}</td>
                  <td>${escapeHtml(p.name)}</td>
                  <td>${p.attempts}</td>
                  <td>${p.solved ? '<span class="verdict-ok">✓</span>' : '<span class="verdict-fail">✗</span>'}</td>
                  <td>${p.solved && p.firstTry ? '✓' : '—'}</td>
                  <td>${p.solveTimeSeconds != null ? formatClock(p.solveTimeSeconds) : '—'}</td>
                  <td>${p.penalty != null ? p.penalty.toFixed(1) : '—'}</td>
                </tr>`).join('')}
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2>Таймлайн посылок <span class="muted small">— всего ${card.timeline.length}</span></h2>
        <div class="table-wrap">
          <table>
            <thead><tr><th>Время</th><th>Задача</th><th>Вердикт</th><th>Язык</th></tr></thead>
            <tbody>
              ${card.timeline.map(s => `
                <tr>
                  <td>${s.relativeTimeSeconds != null ? formatClock(s.relativeTimeSeconds) : '—'}</td>
                  <td class="mono">${escapeHtml(s.problem.index)}</td>
                  <td class="${verdictClass(s.verdict)}">${escapeHtml(s.verdict)}</td>
                  <td>${escapeHtml(s.programmingLanguage)}</td>
                </tr>`).join('')}
            </tbody>
          </table>
        </div>
      </section>
    </div>`
}

// ---------- Представление сводки ----------

/** Детали по языку для таблицы и графика: бакеты вердиктов раскладываются из готовой сводки (агрегация — на сервере). */
function langView(l) {
    const v = l.verdicts || {}
    const ok  = v['OK']                  || 0
    const wa  = v['WRONG_ANSWER']        || 0
    const tle = v['TIME_LIMIT_EXCEEDED'] || 0
    const re  = v['RUNTIME_ERROR']       || 0
    const ce  = v['COMPILATION_ERROR']   || 0
    const other = l.total - ok - wa - tle - re - ce
    return {
        name: l.name, total: l.total, ok, wa, tle, re, ce, other,
        acceptRate: l.total > 0 ? ok / l.total : 0,
        avgTimeMs: l.avgTimeMs, avgMemKb: l.avgMemKb,
    }
}

/** AC rate участника — из готовых solved/attempts сводки. */
function participantView(p) {
    return {
        handle: p.handle, solved: p.solved, attempts: p.attempts,
        rate: p.attempts > 0 ? p.solved / p.attempts : 0,
    }
}

function rateClass(rate) {
    if (rate >= 0.7) return 'rate-high'
    if (rate >= 0.4) return 'rate-mid'
    return 'rate-low'
}

// ---------- Рендер ----------

function renderContestData(id, summary, silent) {
    console.log('[CF] renderContestData start')
    const scrollY = silent ? window.scrollY : 0
    lastSubmissionCount = summary.totalSubmissions
    destroyCharts()

    let verdicts, problems, langs, participants
    try {
        verdicts     = summary.byVerdict || {}
        problems     = summary.problems || []
        langs        = (summary.languages || []).map(langView)
        participants = (summary.participants || []).map(participantView)
        console.log('[CF] view models OK')
    } catch (e) {
        console.error('[CF] view models failed:', e)
        app.innerHTML = `<div class="error">Ошибка отрисовки: ${e.message}</div>`
        return
    }

    const accepted = summary.accepted
    const acceptRate = (summary.acceptRate * 100).toFixed(1)
    const topLangs = langs.slice(0, 15)
    const topParticipants = participants.slice(0, 15)
    const chartAvailable = typeof Chart !== 'undefined'
    const chartWarn = chartAvailable ? '' : '<div class="error" style="margin-bottom:1rem">Chart.js не загружен — графики недоступны</div>'

    console.log('[CF] Chart available:', chartAvailable)

    try {
        app.innerHTML = `
      <div class="contest">
        <a href="#/" class="back">← Назад</a>
        <h1>Контест ${id}</h1>
        ${chartWarn}
        <div class="stats">
          <div class="stat"><div class="stat-label">Посылок</div><div class="stat-value">${summary.totalSubmissions}</div></div>
          <div class="stat"><div class="stat-label">Участников</div><div class="stat-value">${participants.length}</div></div>
          <div class="stat"><div class="stat-label">Принято</div><div class="stat-value">${accepted}</div></div>
          <div class="stat"><div class="stat-label">Accept rate</div><div class="stat-value">${acceptRate}%</div></div>
        </div>

        ${chartAvailable ? `
        <section>
          <h2>Распределение вердиктов</h2>
          <div class="chart-wrap"><canvas id="verdict-chart" height="200"></canvas></div>
        </section>

        <section>
          <h2>Языки программирования — популярность и качество</h2>
          <div class="chart-wrap chart-wide chart-language"><canvas id="language-chart"></canvas></div>
        </section>
        ` : ''}

        <section>
          <h2>Детально по языкам <span class="muted small">— всего ${langs.length}</span></h2>
          <div class="table-wrap">
            <table class="lang-table">
              <thead>
                <tr>
                  <th>Язык</th>
                  <th class="num">Всего</th>
                  <th class="num">OK</th>
                  <th class="num">AC rate</th>
                  <th class="num" title="Wrong Answer">WA</th>
                  <th class="num" title="Time Limit Exceeded">TLE</th>
                  <th class="num" title="Runtime Error">RE</th>
                  <th class="num" title="Compilation Error">CE</th>
                  <th class="num" title="Прочие (MLE, PE, …)">Др</th>
                  <th class="num">Ср. время</th>
                  <th class="num">Ср. память</th>
                </tr>
              </thead>
              <tbody>
                ${langs.map(l => `
                  <tr>
                    <td class="lang-name">${escapeHtml(l.name)}</td>
                    <td class="num">${l.total}</td>
                    <td class="num">${l.ok}</td>
                    <td class="num ${rateClass(l.acceptRate)}">${(l.acceptRate * 100).toFixed(1)}%</td>
                    <td class="num">${l.wa   || '—'}</td>
                    <td class="num">${l.tle  || '—'}</td>
                    <td class="num">${l.re   || '—'}</td>
                    <td class="num">${l.ce   || '—'}</td>
                    <td class="num">${l.other || '—'}</td>
                    <td class="num">${l.avgTimeMs !== null ? Math.round(l.avgTimeMs) + ' мс' : '—'}</td>
                    <td class="num">${l.avgMemKb  !== null ? Math.round(l.avgMemKb)  + ' КБ' : '—'}</td>
                  </tr>
                `).join('')}
              </tbody>
            </table>
          </div>
        </section>

        <section>
          <h2>Топ участников</h2>
          <div class="table-wrap">
            <table>
              <thead><tr><th>#</th><th>Handle</th><th>Решено</th><th>Попыток</th><th>AC rate</th></tr></thead>
              <tbody>
                ${topParticipants.map((p, i) => `
                  <tr><td class="muted">${i + 1}</td>
                  <td><a class="mono" href="#/contest/${id}/user/${encodeURIComponent(p.handle)}">${escapeHtml(p.handle)}</a></td>
                  <td>${p.solved}</td><td>${p.attempts}</td><td>${(p.rate * 100).toFixed(0)}%</td></tr>
                `).join('')}
              </tbody>
            </table>
          </div>
        </section>

        <section>
          <h2>Задачи</h2>
          <div class="table-wrap">
            <table>
              <thead><tr><th>#</th><th>Название</th><th>Rating</th><th>Попыток</th><th>Решено</th><th>Solve rate</th></tr></thead>
              <tbody>
                ${problems.map(p => `
                  <tr><td class="mono">${escapeHtml(p.index)}</td><td>${escapeHtml(p.name)}</td>
                  <td class="muted">${p.rating ?? '—'}</td><td>${p.attempts}</td>
                  <td>${p.solved}</td><td>${(p.attempts ? p.solved / p.attempts * 100 : 0).toFixed(1)}%</td></tr>
                `).join('')}
              </tbody>
            </table>
          </div>
        </section>
      </div>
    `
        console.log('[CF] innerHTML set, DOM updated')
    } catch (e) {
        console.error('[CF] innerHTML failed:', e)
        app.innerHTML = `<div class="error">Ошибка рендера HTML: ${e.message}</div>`
        return
    }

    if (!chartAvailable) {
        if (silent) window.scrollTo(0, scrollY)
        return
    }

    const anim = silent ? { animation: false } : {}

    try {
        const verdictColors = {
            OK: '#22c55e', WRONG_ANSWER: '#ef4444', TIME_LIMIT_EXCEEDED: '#f97316',
            MEMORY_LIMIT_EXCEEDED: '#eab308', RUNTIME_ERROR: '#a855f7',
            COMPILATION_ERROR: '#64748b', IDLENESS_LIMIT_EXCEEDED: '#f59e0b',
            PRESENTATION_ERROR: '#f43f5e', FAILED: '#dc2626',
            REJECTED: '#b91c1c', SKIPPED: '#94a3b8',
        }
        const verdictLabels = Object.keys(verdicts).sort((a, b) => verdicts[b] - verdicts[a])

        currentChart = new Chart(document.getElementById('verdict-chart'), {
            type: 'doughnut',
            data: { labels: verdictLabels, datasets: [{
                    data: verdictLabels.map((l) => verdicts[l]),
                    backgroundColor: verdictLabels.map((l) => verdictColors[l] || '#64748b'),
                    borderWidth: 0 }]},
            options: { ...anim, plugins: { legend: { labels: { color: '#cbd5e1', font: { size: 11 } } } } },
        })
        console.log('[CF] verdict chart OK')
    } catch (e) { console.error('[CF] verdict chart failed:', e) }

    try {
        // Стековая гистограмма: для каждого языка — сколько OK/WA/TLE/...
        currentLanguageChart = new Chart(document.getElementById('language-chart'), {
            type: 'bar',
            data: {
                labels: topLangs.map(l => l.name),
                datasets: [
                    { label: 'OK',  data: topLangs.map(l => l.ok),   backgroundColor: '#22c55e' },
                    { label: 'WA',  data: topLangs.map(l => l.wa),   backgroundColor: '#ef4444' },
                    { label: 'TLE', data: topLangs.map(l => l.tle),  backgroundColor: '#f97316' },
                    { label: 'RE',  data: topLangs.map(l => l.re),   backgroundColor: '#a855f7' },
                    { label: 'CE',  data: topLangs.map(l => l.ce),   backgroundColor: '#64748b' },
                    { label: 'Др',  data: topLangs.map(l => l.other), backgroundColor: '#94a3b8' },
                ],
            },
            options: {
                indexAxis: 'y',
                ...anim,
                plugins: {
                    legend: { position: 'bottom', labels: { color: '#cbd5e1', font: { size: 11 } } },
                    tooltip: {
                        backgroundColor: '#1e293b', borderColor: '#334155', borderWidth: 1,
                        titleColor: '#e2e8f0', bodyColor: '#e2e8f0',
                    },
                },
                scales: {
                    x: { stacked: true, ticks: { color: '#94a3b8', precision: 0 }, grid: { color: '#334155' } },
                    y: { stacked: true, ticks: { color: '#cbd5e1', font: { size: 11 } }, grid: { display: false } },
                },
            },
        })
        console.log('[CF] language chart OK')
    } catch (e) { console.error('[CF] language chart failed:', e) }

    if (silent) window.scrollTo(0, scrollY)
}

function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, (c) => ({
        '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
    }[c]))
}