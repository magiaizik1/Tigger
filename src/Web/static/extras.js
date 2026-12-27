import {avatarImage, avatarIds as AVATARS} from './avatar.js';
// TIGGER bonus screens. Server DTOs and public API routes are authoritative.
// No game moves, answers, tournament results or credentials are generated here.
import {mountTopicPicker, renderQuestion, renderAnswerFeedback, mountTutor} from './learning.js';
import {renderBoard, renderDice} from './board.js';
import {loadAccessProfile, applyAccessProfile, narrate, stopAccessibleFeedback} from './accessibility.js';

const TOKEN_STYLES = ['default', 'star', 'diamond', 'ring', 'stripe', 'shield'];
const DIFFICULTIES = ['EASY', 'MEDIUM', 'HARD'];
const STEPS = ['SETUP', 'ROLL', 'CHOOSE_TOKEN', 'MOVE', 'QUESTION', 'SURPRISE',
    'BLOCK_CAPTURE', 'FINISH', 'ACCESSIBILITY'];
const STEP_NAMES = ['Game setup', 'Roll the dice', 'Choose a token', 'Move a token',
    'Answer a question', 'Surprise squares', 'Double block and capture', 'Reach the finish', 'Accessibility'];
const PROFILE_KEY = 'tigger.profileSession.v1'; // read only; game.js owns this receipt
const validId = value => typeof value === 'string'
    && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);
const textValue = value => typeof value === 'string' && value.trim().length > 0;
const int = value => Number.isSafeInteger(value) && value >= 0;
const list = value => Array.isArray(value);
const title = value => String(value).toLowerCase().replaceAll('_', ' ').replace(/\b\w/g, c => c.toUpperCase());
const roomCode = value => typeof value === 'string' && /^[A-Z0-9]{6,8}$/i.test(value);
const bearer = value => typeof value === 'string' && /^[A-Za-z0-9._~+/-]+={0,2}$/.test(value) && value.length <= 512;
const errorText = error => error?.name === 'ApiError' && textValue(error.message)
    ? error.message : 'The request could not be completed. Please try again.';
const authFailure = error => error?.status === 401 || error?.status === 403;
const uncertain = error => ['NETWORK_ERROR', 'TIMEOUT'].includes(error?.errorCode) || error?.status >= 500;
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
const pathId = value => {
    if (!validId(value)) throw new TypeError('A valid identifier is required.');
    return value;
};
function uuid() {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    const hex = Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');
    return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}
function getStorage(key) {
    try { return JSON.parse(sessionStorage.getItem(key)); } catch { return null; }
}
function putStorage(key, value) {
    try {
        if (value === null) sessionStorage.removeItem(key);
        else sessionStorage.setItem(key, JSON.stringify(value));
    } catch { /* The screen remains usable without browser storage. */ }
}
function element(parent, tag, value, className) {
    const node = parent.ownerDocument.createElement(tag);
    if (value !== undefined) node.textContent = String(value);
    if (className) node.className = className;
    parent.append(node);
    return node;
}
function button(parent, caption, action, {disabled = false, key = caption} = {}) {
    const node = element(parent, 'button', caption);
    node.type = 'button';
    node.disabled = disabled;
    node.dataset.focusKey = key;
    node.addEventListener('click', () => { if (!node.disabled && node.isConnected && parent.contains(node)) action(); });
    return node;
}
function actions(parent) { return element(parent, 'div', undefined, 'lobby-actions extras-actions'); }
function field(parent, label, name, {value = '', maxLength, placeholder, required = true, sensitive = false} = {}) {
    const container = element(parent, 'label', label);
    const input = element(container, 'input');
    input.name = name;
    input.dataset.focusKey = name;
    input.value = value;
    input.required = required;
    if (maxLength) input.maxLength = maxLength;
    if (placeholder) input.placeholder = placeholder;
    if (sensitive) input.autocomplete = 'off';
    return input;
}
function select(parent, label, name, values, current) {
    const input = element(element(parent, 'label', label), 'select');
    input.name = name;
    input.dataset.focusKey = name;
    for (const value of values) element(input, 'option', title(value)).value = value;
    input.value = values.includes(current) ? current : values[0];
    return input;
}
function submit(parent, caption) {
    const node = element(parent, 'button', caption);
    node.type = 'submit';
    node.dataset.focusKey = caption;
    return node;
}
function panel(parent, heading) {
    const section = element(parent, 'section', undefined, 'extras-section');
    section.dataset.accessSurface = '';
    element(section, 'h3', heading);
    return section;
}
function announce(ctx, message) { ctx.status.textContent = message; }
// Preserve semantic focus across disabling controls and replacing DOM nodes.
const focusSelector = 'button,input,select,textarea,a,[tabindex]';
// Track a heading focused automatically during the current answer operation.
// It is a fallback, not evidence that the user chose to move focus elsewhere.
const answerFocus = new WeakMap();
function focusKey(node) {
    if (node.dataset?.focusKey) return 'key:' + node.dataset.focusKey;
    if (node.id) return 'id:' + node.id;
    if (node.name) return 'name:' + node.name;
    const label = node.getAttribute('aria-label') || node.textContent?.trim();
    return label ? node.tagName + ':' + label : null;
}
function captureFocus(container) {
    const node = container.ownerDocument.activeElement;
    if (!node || !container.contains(node)) return null;
    const key = focusKey(node);
    const matches = Array.from(container.querySelectorAll(focusSelector)).filter(el => focusKey(el) === key);
    return {node, key, index: Math.max(0, matches.indexOf(node))};
}
function restoreFocus(container, saved) {
    if (!saved) return;
    const doc = container.ownerDocument;
    const active = doc.activeElement;
    // Never steal focus if the user moved to a different enabled control.
    if (active && active !== saved.node && active !== doc.body && active !== doc.documentElement
            && active.isConnected && !active.disabled) return;
    if (container.contains(saved.node) && !saved.node.disabled) {
        saved.node.focus({preventScroll:true});
        return;
    }
    const matches = Array.from(container.querySelectorAll(focusSelector)).filter(node =>
        saved.key !== null && focusKey(node) === saved.key);
    const replacement = matches[saved.index];
    if (replacement && !replacement.disabled) {
        replacement.focus({preventScroll:true});
        return;
    }
    const heading = container.querySelector('h2,h3');
    if (heading) {
        heading.tabIndex = -1;
        heading.focus({preventScroll:true});
        const pending = answerFocus.get(doc);
        if (pending && doc.activeElement === heading) pending.fallback = heading;
    }
}
async function answerWithFocus(ctx, index, submit) {
    if (!ctx.alive() || ctx.busy) return false;
    const doc = ctx.frame.ownerDocument;
    const pending = {fallback: null};
    answerFocus.set(doc, pending);
    let result;
    try {
        result = await submit(index);
    } finally {
        if (answerFocus.get(doc) === pending) answerFocus.delete(doc);
    }
    if (!ctx.alive() || ctx.busy) return result;

    const active = doc.activeElement;
    // Keep deliberate focus changes, but replace our temporary heading fallback
    // with the actual continuation or retry control once the answer is settled.
    if (active && active !== pending.fallback && active !== doc.body && active !== doc.documentElement
            && active.isConnected && !active.disabled) return result;

    const buttons = Array.from(ctx.body.querySelectorAll('button'))
        .filter(node => !node.disabled);
    const target = buttons.find(node => node.dataset.focusKey === 'answer-continue')
        ?? buttons.find(node => node.dataset.answerIndex === String(index))
        ?? buttons.find(node => node.dataset.focusKey === 'Restart tutorial')
        ?? ctx.body.querySelector('h3');

    if (target) {
        if (target.tagName === 'H3') target.tabIndex = -1;
        target.focus({preventScroll:true});
    }
    return result;
}
function renderInto(container, render) {
    const saved = captureFocus(container);
    container.replaceChildren();
    render();
    restoreFocus(container, saved);
}
function installStyle(doc) {
    if (doc.getElementById('tigger-extras-style')) return;
    const style = doc.createElement('style');
    style.id = 'tigger-extras-style';
    style.textContent = `
.extras-screen {display:grid;gap:1rem;min-width:0;max-width:74rem;margin:0 auto}
.extras-screen > h2,.extras-status:empty {margin:0}
.extras-section {display:grid;gap:.7rem;min-width:0;border:1px solid var(--edge,#415270);
 border-radius:.8rem;background:var(--card,#1c253a);padding:clamp(.8rem,2.5vw,1.4rem);overflow-wrap:anywhere}
.extras-section h3,.extras-section p {margin:0}
.extras-section form {display:grid;gap:.6rem;min-width:0}
.extras-section label {min-width:0;max-width:100%}
.extras-section button,.extras-section select,.extras-section input {max-width:100%;min-width:0}
.extras-actions {display:flex;flex-wrap:wrap;gap:.55rem}
.extras-status {overflow-wrap:anywhere}
.extras-grid {display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,17rem),1fr));gap:.7rem;min-width:0}
.extras-card,.extras-match {border:1px solid var(--edge,#415270);border-radius:.5rem;padding:.75rem;min-width:0;overflow-wrap:anywhere}
.extras-card h4,.extras-match h4 {margin:0 0 .4rem}
.extras-match[data-next=true] {border:2px solid var(--gold,#ffcd77)}
.extras-round {display:grid;gap:.55rem;align-content:start;min-width:0}
.extras-round h4 {margin:0}
.extras-bracket {display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,15rem),1fr));gap:.8rem}
.extras-board-scroll {max-width:100%;overflow:auto;min-width:0}
.extras-board {width:100%;max-width:45rem}
.extras-progress {width:100%;max-width:100%}
.extras-preview {display:flex;align-items:center;flex-wrap:wrap;gap:12px;padding:12px;
 border-radius:10px;border:2px solid var(--gold);background:var(--surface);line-height:1.4}
.extras-preview span {min-width:0}
.extras-card,.extras-match {background:var(--surface)}
.award-mark {display:inline-grid;place-items:center;border-radius:50%;width:2em;height:2em;
 background:var(--gold);color:var(--background);margin-bottom:8px;font-weight:bold}
[data-high-contrast=true] .extras-section,[data-high-contrast=true] .extras-match,
[data-high-contrast=true] .extras-card {background:#000;color:#fff;border-color:#fff}
[data-high-contrast=true] .extras-match[data-next=true] {border-style:double}
`;
    doc.head.append(style);
}

/** Owns one mounted screen and aborts all outstanding screen requests on destroy. */
function screen(root, api, heading) {
    if (!root?.ownerDocument || typeof api?.request !== 'function') throw new TypeError('Screen and API are required.');
    installStyle(root.ownerDocument);
    const frame = element(root, 'section', undefined, 'extras-screen');
    frame.setAttribute('aria-label', heading);
    const h = element(frame, 'h2', heading);
    h.tabIndex = -1;
    const status = element(frame, 'p', '', 'extras-status');
    status.setAttribute('role', 'status');
    status.setAttribute('aria-live', 'polite');
    const body = element(frame, 'div', undefined, 'extras-screen');
    const controller = new AbortController();
    const cleanups = [];
    let busy = false, operationEpoch = 0;
    const storedId = api.getProfileSession?.()?.profile?.profileId ?? getStorage(PROFILE_KEY)?.profile?.profileId;
    let access = loadAccessProfile(validId(storedId) ? storedId : null);
    const disabled = new Map();
    const alive = () => !controller.signal.aborted && root.contains(frame);
    function lock() {
        for (const node of frame.querySelectorAll('button,input,select,textarea')) {
            disabled.set(node, node.disabled);
            node.disabled = true;
        }
        frame.setAttribute('aria-busy', 'true');
    }
    function unlock() {
        for (const [node, original] of disabled) if (frame.contains(node)) node.disabled = original;
        disabled.clear();
        frame.removeAttribute('aria-busy');
    }
    applyAccessProfile(root, access);
    const ctx = {
        frame, body, status, alive, get busy() { return busy; }, get operationEpoch() { return operationEpoch; }, get access() { return access; },
        request: async (path, method = 'GET', value = null, token = null) => {
            if (!alive()) throw new DOMException('Screen closed.', 'AbortError');
            const result = await api.request(path, method, value, token, {signal: controller.signal});
            if (!alive()) throw new DOMException('Screen closed.', 'AbortError');
            return result;
        },
        run: async (work, {message = 'Loading…', onError} = {}) => {
            if (!alive() || busy) return false;
            // Disable may immediately blur the active control in a real browser.
            const savedFocus = captureFocus(frame);
            busy = true;
            operationEpoch++;
            lock();
            announce(ctx, message);
            try {
                await work();
                if (alive() && status.textContent === message) announce(ctx, '');
                return true;
            } catch (error) {
                if (alive()) {
                    announce(ctx, errorText(error));
                    onError?.(error);
                }
                return false;
            } finally {
                busy = false;
                if (alive()) {
                    unlock();
                    restoreFocus(frame, savedFocus);
                }
            }
        },
        setOwner(profileId) {
            access = loadAccessProfile(profileId);
            applyAccessProfile(root, access);
        },
        onDestroy(fn) { cleanups.push(fn); },
        onAccess: null,
        handle: {
            destroy() {
                if (controller.signal.aborted) return;
                controller.abort();
                cleanups.forEach(fn => fn());
                stopAccessibleFeedback();
                frame.remove();
            },
            setAccessProfile(profile) {
                if (!alive()) return;
                access = profile;
                applyAccessProfile(root, profile);
                ctx.onAccess?.();
            }
        }
    };
    return ctx;
}
function validateProfile(value) {
    if (!validId(value?.profileId) || !textValue(value.name) || !AVATARS.includes(value.avatarId)
            || !TOKEN_STYLES.includes(value.tokenStyle) || !list(value.preferredTopics)
            || value.preferredTopics.length > 3 || value.preferredTopics.some(t => !textValue(t) || t === 'UNCLASSIFIED')
            || new Set(value.preferredTopics).size !== value.preferredTopics.length) {
        throw new TypeError('Invalid profile response.');
    }
    return value;
}
export function validateReceipt(value) {
    if (!bearer(value?.token)) throw new TypeError('Invalid profile receipt.');
    validateProfile(value.profile);
    return value;
}
async function getTopics(ctx) {
    const topics = await ctx.request('/api/topics');
    if (!list(topics) || topics.some(t => !textValue(t?.id) || !textValue(t.label)
            || typeof t.available !== 'boolean')) throw new TypeError('Invalid topic catalog.');
    return topics;
}
function currentCredential(api, profileId) {
    // The shell owns/stores the receipt; do not create another token store.
    // The optional accessor also supports browsers in which sessionStorage is unavailable.
    const receipt = api.getProfileSession?.() ?? getStorage(PROFILE_KEY);
    return receipt?.profile?.profileId === profileId && bearer(receipt.token) ? receipt.token : null;
}
function topicList(parent, topics) {
    if (topics?.length) element(parent, 'p', 'Topics: ' + topics.map(title).join(', '));
}
function readButton(parent, text) {
    button(parent, 'Read aloud', () => narrate(typeof text === 'function' ? text() : text));
}

// Reuse the shell's settings lifecycle and profile-scoped preferences rather
// than mounting another editor or implicitly submitting a profile draft.
function accessibilityShortcut(parent, ctx) {
    const doc = parent.ownerDocument;
    const trigger = doc.getElementById('access-button');
    if (!trigger) return;
    button(parent, 'Accessibility settings', () => {
        if (!ctx.alive() || ctx.busy || !trigger.isConnected || trigger.disabled) return;
        if (trigger.getAttribute('aria-expanded') !== 'true') trigger.click();
        else doc.getElementById('access-settings')?.querySelector('input,select,button')?.focus();
    });
}

export function renderAchievements(root, achievements) {
    if (!list(achievements)) throw new TypeError('Achievements must be an array.');
    root.replaceChildren();
    const section = panel(root, 'Achievements');
    if (!achievements.length) { element(section, 'p', 'No achievements earned yet.'); return; }
    const grid = element(section, 'div', undefined, 'extras-grid');
    for (const achievement of achievements) {
        if (!textValue(achievement?.name) || !textValue(achievement.description)) continue;
        const card = element(grid, 'article', undefined, 'extras-card');
        element(card, 'span', '✓', 'award-mark').setAttribute('aria-hidden','true');
        element(card, 'h4', achievement.name);
        element(card, 'p', achievement.description);
        const date = new Date(achievement.earnedAt);
        if (Number.isFinite(date.getTime())) {
            const time = element(card, 'time', 'Earned ' + date.toLocaleDateString('en'));
            time.dateTime = date.toISOString();
        }
    }
}

/** Edit or register the authenticated profile. Never list other players' private profiles. */
export function mountProfile(root, api, onSelected, {create = false} = {}) {
    const ctx = screen(root, api, 'Player profile');
    let profile = null, topics = [], ranked = [], achievements = [];
    const tokenMarks = {default:'●',star:'★',diamond:'◆',ring:'◎',stripe:'▥',shield:'⬟'};

    function draw() {
        renderInto(ctx.body, () => {
            const section = panel(ctx.body, profile ? 'Your profile' : 'Create a player profile');
            if (profile) element(section, 'p', 'Signed in as ' + profile.name);
            else element(section, 'p', 'Create a profile to play online and save your learning progress.');
            const form = element(section, 'form');
            const name = field(form, 'Player name', 'name', {value: profile?.name ?? '', maxLength: 100});
            const avatar = select(form, 'Avatar', 'avatarId', AVATARS, profile?.avatarId);
            const style = select(form, 'Token style', 'tokenStyle', TOKEN_STYLES, profile?.tokenStyle);
            const preview = element(form, 'p', '', 'extras-preview');
            preview.setAttribute('role','status');
            preview.setAttribute('aria-live','polite');
            function previewSelection() {
                preview.replaceChildren(avatarImage(form.ownerDocument, avatar.value, 64));
                element(preview, 'span', title(avatar.value)
                    + '  ·  ' + tokenMarks[style.value] + ' ' + title(style.value));
            }
            avatar.addEventListener('change', previewSelection);
            style.addEventListener('change', previewSelection);
            previewSelection();
            accessibilityShortcut(section, ctx);
            ranked = (profile?.preferredTopics ?? []).filter(t => topics.some(row => row.id === t && row.available));
            if (profile) {
                const picker = element(form, 'div');
                mountTopicPicker(picker, topics, ranked, selection => { ranked = selection; });
                submit(form, 'Save changes');
            } else submit(form, 'Create profile');
            form.addEventListener('submit', event => {
                event.preventDefault();
                if (!name.value.trim() || ctx.busy || !ctx.alive() || !form.isConnected) return;
                if (!AVATARS.includes(avatar.value) || !TOKEN_STYLES.includes(style.value)) {
                    announce(ctx,'Choose a supported avatar and token style.'); return;
                }
                const draft = {name: name.value.trim(), avatarId: avatar.value, tokenStyle: style.value};
                void ctx.run(async () => {
                    if (profile) {
                        const updated = validateProfile(await ctx.request('/api/profile', 'PUT',
                            {profileId: profile.profileId, ...draft, preferredTopics: [...ranked]}));
                        if (updated.profileId !== profile.profileId) throw new TypeError('Profile identity changed.');
                        profile = updated;
                        draw();
                        const token = currentCredential(api, profile.profileId);
                        if (token && onSelected) await onSelected({profile, token});
                        else if (ctx.alive()) announce(ctx, 'Profile saved. Return to the menu to continue.');
                    } else {
                        const receipt = validateReceipt(await ctx.request('/api/profile/register', 'POST', draft));
                        profile = receipt.profile;
                        ctx.setOwner(profile.profileId);
                        // Hand the server-issued receipt to game.js. Never display the token.
                        if (onSelected) await onSelected(receipt);
                        if (ctx.alive()) await loadProfile();
                    }
                }, {message: 'Saving profile…'});
            });
            if (profile) {
                const row = actions(section);
                button(row, 'Use this profile', () => {
                    const token = currentCredential(api, profile.profileId);
                    if (!token) { announce(ctx, 'Use the main navigation to continue with the authenticated profile.'); return; }
                    void ctx.run(async () => { await onSelected?.({profile, token}); });
                }, {disabled: typeof onSelected !== 'function'});
                const achievementHost = element(ctx.body, 'div');
                renderAchievements(achievementHost, achievements);
            }
        });
    }
    async function loadProfile() {
        try { profile = validateProfile(await ctx.request('/api/profile')); }
        catch (error) {
            if (!authFailure(error)) throw error;
            profile = null;
        }
        if (profile) {
            ctx.setOwner(profile.profileId);
            topics = await getTopics(ctx);
            achievements = await ctx.request('/api/profile/achievements');
            if (!list(achievements)) throw new TypeError('Invalid achievements response.');
        }
        if (ctx.alive()) draw();
    }
    if (create) draw();
    else void ctx.run(loadProfile, {onError: () => button(ctx.body, 'Retry', () => void ctx.run(loadProfile))});
    return ctx.handle;
}

function validQuestion(q) {
    return int(q?.id) && q.id > 0 && textValue(q.topic) && DIFFICULTIES.includes(q.difficulty)
        && textValue(q.text) && list(q.options) && q.options.length === 4 && q.options.every(textValue);
}
function validAnswer(answer, q) {
    return answer?.questionId === q.id && int(answer.selectedIndex) && answer.selectedIndex < 4
        && int(answer.correctIndex) && answer.correctIndex < 4
        && answer.correct === (answer.selectedIndex === answer.correctIndex)
        && Number.isSafeInteger(answer.movementDelta);
}
function practiceSnapshot(snapshot) {
    if (!validId(snapshot?.sessionId) || !int(snapshot.questionNumber) || !int(snapshot.total)
            || !int(snapshot.correct) || snapshot.correct > snapshot.total || snapshot.questionNumber > snapshot.total
            || typeof snapshot.finished !== 'boolean' || !list(snapshot.topics)
            || (snapshot.finished ? snapshot.question !== null || snapshot.lastAnswer != null
                || snapshot.lastAnswerEventId != null || snapshot.questionNumber !== snapshot.total
                : snapshot.questionNumber < 1 || !validQuestion(snapshot.question)
                  || (snapshot.lastAnswer == null ? snapshot.lastAnswerEventId != null
                      : !validId(snapshot.lastAnswerEventId) || !validAnswer(snapshot.lastAnswer, snapshot.question)))
            || (snapshot.lastAnswer?.correct && snapshot.correct < 1)
            || snapshot.correct > (snapshot.finished ? snapshot.total : snapshot.questionNumber - 1
                + (snapshot.lastAnswer?.correct ? 1 : 0))) throw new TypeError('Invalid practice snapshot.');
    return snapshot;
}

// Persist only a pending selection and its session/question identity, never
// an answer key or token. Memory supports remounts when storage is unavailable.
const pendingPracticeAnswers = new Map();
const recentPracticeIds = new Map();
export function mountPractice(root, api, onTutor, onReport, options = {}) {
    const ctx = screen(root, api, 'Practice');
    let profile = null, topics = [], ranked = [], current = null, tutorHandle;
    let lockedAnswer = null, difficulty = 'MEDIUM', count = 5;
    const seen = new Set(), stats = new Map();
    const storageKey = () => 'tigger.practice.id.' + profile.profileId;
    const pendingKey = () => 'tigger.practice.pending.' + profile.profileId;
    function readPending() {
        const pending = pendingPracticeAnswers.get(profile.profileId) ?? getStorage(pendingKey());
        return validId(pending?.sessionId) && int(pending.questionNumber) && pending.questionNumber > 0
            && int(pending.questionId) && int(pending.index) && pending.index < 4 ? pending : null;
    }
    function savePending(value) {
        if (value) pendingPracticeAnswers.set(profile.profileId, value);
        else pendingPracticeAnswers.delete(profile.profileId);
        putStorage(pendingKey(), value);
    }
    function syncPending(snapshot, fresh) {
        const pending = readPending();
        if (!pending) { lockedAnswer = null; return; }
        if ((fresh && pending.sessionId !== snapshot.sessionId)
                || (pending.sessionId === snapshot.sessionId && (snapshot.finished
                    || snapshot.questionNumber > pending.questionNumber
                    || (snapshot.questionNumber === pending.questionNumber && snapshot.lastAnswer)))) {
            savePending(null);
            lockedAnswer = null;
            return;
        }
        lockedAnswer = pending.sessionId === snapshot.sessionId
            && pending.questionNumber === snapshot.questionNumber
            && pending.questionId === snapshot.question?.id ? pending.index : null;
    }
    const route = () => '/api/practice/' + pathId(current.sessionId);
    function closeTutor() { if (tutorHandle) { tutorHandle.close(); tutorHandle = null; } }
    ctx.onDestroy(closeTutor);
    function setSnapshot(value, fresh = false) {
        const snapshot = practiceSnapshot(value);
        if (!fresh && current && snapshot.sessionId !== current.sessionId) throw new TypeError('Practice session changed.');
        if (!fresh && current && (snapshot.questionNumber < current.questionNumber
                || (current.finished && !snapshot.finished)
                || (snapshot.questionNumber === current.questionNumber && current.lastAnswer
                    && !snapshot.lastAnswer && !snapshot.finished))) throw new TypeError('Stale practice response.');
        if (fresh) { seen.clear(); stats.clear(); }
        if (snapshot.lastAnswer && !seen.has(snapshot.lastAnswerEventId)) {
            seen.add(snapshot.lastAnswerEventId);
            const row = stats.get(snapshot.question.topic) ?? {attempts: 0, correct: 0};
            row.attempts++;
            if (snapshot.lastAnswer.correct) row.correct++;
            stats.set(snapshot.question.topic, row);
        }
        syncPending(snapshot, fresh);
        closeTutor();
        current = snapshot;
        recentPracticeIds.set(profile.profileId, snapshot.sessionId);
        putStorage(storageKey(), snapshot.sessionId);
        draw();
    }
    function setup() {
        closeTutor();
        current = null;
        lockedAnswer = null;
        renderInto(ctx.body, () => {
            const section = panel(ctx.body, 'Start practice');
            const form = element(section, 'form');
            const topicHost = element(form, 'div');
            mountTopicPicker(topicHost, topics, ranked, selection => { ranked = selection; });
            topicHost.querySelectorAll('select').forEach((control,i) => {
                control.dataset.focusKey = 'practice-topic-' + i;
            });
            const level = select(form, 'Difficulty', 'difficulty', DIFFICULTIES, difficulty);
            const length = select(form, 'Number of questions', 'count', ['5','10','15'], String(count));
            element(form, 'p', 'No timer. If fewer questions are available, the session uses the available pool.');
            submit(form, 'Start practice');
            form.addEventListener('submit', event => {
                event.preventDefault();
                if (ctx.busy) return;
                difficulty = level.value;
                count = Number(length.value);
                void ctx.run(async () => setSnapshot(await ctx.request('/api/practice', 'POST',
                    {topics: [...ranked], difficulty, count}), true), {message: 'Starting practice…'});
            });
            const saved = recentPracticeIds.get(profile.profileId) ?? getStorage(storageKey());
            if (validId(saved)) button(section, 'Resume last practice', () => {
                void ctx.run(async () => {
                    const resumed = practiceSnapshot(await ctx.request('/api/practice/' + saved));
                    if (resumed.sessionId !== saved) throw new TypeError('Practice session changed.');
                    setSnapshot(resumed, true);
                },
                    {onError: error => {
                        if (authFailure(error) || error?.status === 404) {
                            recentPracticeIds.delete(profile.profileId);
                            putStorage(storageKey(), null);
                            if (readPending()?.sessionId === saved) savePending(null);
                            setup();
                            announce(ctx, 'The saved practice session is no longer available.');
                        }
                    }});
            });
        });
    }
    function refresh() { return ctx.run(async () => setSnapshot(await ctx.request(route()))); }
    async function recover(error) {
        if (!ctx.alive()) return;
        try {
            setSnapshot(await ctx.request(route()));
            announce(ctx, current.lastAnswer || current.finished
                ? 'Recovered the latest practice state.'
                : 'Review the current question before retrying.');
        } catch { if (ctx.alive()) announce(ctx, errorText(error) + ' Refresh before retrying.'); }
    }
    async function answer(index) {
        if (!ctx.alive() || ctx.busy || !current || current.finished || current.lastAnswer
                || !int(index) || index >= 4 || (lockedAnswer !== null && lockedAnswer !== index)) return false;
        lockedAnswer = index;
        const questionNumber = current.questionNumber;
        // Store BEFORE the request: persistence failure may leave a frozen
        // selection on the server with no confirmed lastAnswer in its DTO.
        savePending({sessionId:current.sessionId, questionNumber,
            questionId:current.question.id, index});
        return ctx.run(async () => {
            try {
                setSnapshot(await ctx.request(route() + '/answer', 'POST', {answerIndex: index, questionNumber}));
            } catch (error) {
                await recover(error);
                if (ctx.alive()) draw();
            }
        }, {message: 'Submitting answer…'});
    }
    function next() {
        if (!current?.lastAnswerEventId || ctx.busy) return;
        const answeredEventId = current.lastAnswerEventId;
        void ctx.run(async () => {
            try { setSnapshot(await ctx.request(route() + '/next', 'POST', {answeredEventId})); }
            catch (error) { await recover(error); }
        }, {message: 'Continuing…'});
    }
    function showTutor(host) {
        if (ctx.busy || !current?.lastAnswerEventId || !ctx.alive()) return;
        closeTutor();
        const sessionId = current.sessionId, eventId = current.lastAnswerEventId;
        host.dataset.eventId = eventId;
        tutorHandle = mountTutor(host, async request => {
            if (!ctx.alive() || current.sessionId !== sessionId || current.lastAnswerEventId !== eventId)
                throw new Error('The question changed.');
            const body = {...request, eventId};
            const reply = onTutor
                ? await onTutor(sessionId, body)
                : await ctx.request('/api/practice/' + sessionId + '/tutor', 'POST', body);
            if (!ctx.alive() || current.sessionId !== sessionId || current.lastAnswerEventId !== eventId)
                throw new Error('The question changed.');
            return reply;
        }, () => { tutorHandle = null; });
    }
    function draw() {
        if (!ctx.alive() || !current) return;
        renderInto(ctx.body, () => {
            const section = panel(ctx.body, current.finished ? 'Practice complete' : 'Practice session');
            const answered = current.finished ? current.total : current.questionNumber - 1 + (current.lastAnswer ? 1 : 0);
            const progress = element(section, 'progress', undefined, 'extras-progress');
            progress.max = current.total || 1;
            progress.value = answered;
            progress.setAttribute('aria-label', answered + ' of ' + current.total + ' answered');
            element(section, 'p', current.correct + ' correct · ' + answered + ' of ' + current.total + ' answered');
            topicList(section, current.topics);
            if (current.finished) {
                element(section, 'p', current.total ? 'Result: ' + current.correct + '/' + current.total
                    + ' (' + Math.round(100 * current.correct / current.total) + '%)' : 'No questions were available for this selection.');
                if (seen.size === current.total && current.total) {
                    const summary = element(section, 'ul');
                    for (const [topic, row] of stats) element(summary, 'li', title(topic) + ': ' + row.correct + '/' + row.attempts);
                } else if (current.total) element(section, 'p', 'See the learning report for the complete topic history.');
                const row = actions(section);
                button(row, 'Practice again', setup);
                button(row, 'Learning report', () => onReport?.(), {disabled: typeof onReport !== 'function'});
                return;
            }
            element(section, 'p', 'Question ' + current.questionNumber + ' of ' + current.total);
            const question = element(section, 'div');
            const q = current.question;
            const tutorHost = element(section, 'div');
            // learning.js uses its own per-question feedback state; replay only the DTO
            // when rendering an already-confirmed answer, not the answer action.
            renderQuestion(question, q, index => answerWithFocus(ctx, index, answer), {textPercent: 100});
            question.querySelectorAll('button').forEach((node,i) => {
                node.dataset.focusKey = 'practice-question-' + current.sessionId + '-' + current.questionNumber + '-' + i;
                node.dataset.answerIndex = String(i);
            });
            if (current.lastAnswer) renderAnswerFeedback(question, current.lastAnswer, () => showTutor(tutorHost));
            else if (lockedAnswer !== null) {
                question.querySelectorAll('button').forEach((node, index) => { node.disabled = index !== lockedAnswer; });
                element(section, 'p', 'Retry the original selected answer if it was not saved.');
            }
            const row = actions(section);
            readButton(row, () => q.text + '. ' + q.options.map((option, i) => 'ABCD'[i] + '. ' + option).join('. ')
                + (current.lastAnswer ? '. ' + (current.lastAnswer.correct ? 'Correct.' : 'Incorrect.')
                    + ' Correct answer: ' + q.options[current.lastAnswer.correctIndex] : ''));
            if (current.lastAnswer) button(row, current.questionNumber === current.total ? 'Finish practice' : 'Next', next, {key:'answer-continue'});
            button(row, 'Refresh', refresh);
            button(row, 'Practice setup', setup);
        });
    }
    void ctx.run(async () => {
        profile = validateProfile(await ctx.request('/api/profile'));
        ctx.setOwner(profile.profileId);
        topics = await getTopics(ctx);
        ranked = list(options.recommendedTopics) && options.recommendedTopics.length
            ? [...new Set(options.recommendedTopics)].filter(t => topics.some(row => row.id === t && row.available)).slice(0, 3)
            : profile.preferredTopics.filter(t => topics.some(row => row.id === t && row.available));
        setup();
    });
    return ctx.handle;
}

function tutorialReceipt(value, expectedId = null) {
    if (!validId(value?.tutorialId) || (expectedId && value.tutorialId !== expectedId)
            || !STEPS.includes(value.state?.step) || !textValue(value.state.instruction)
            || typeof value.state.completed !== 'boolean') throw new TypeError('Invalid tutorial response.');
    const frame = value.demoSnapshot;
    if (frame == null) {
        if (!value.state.completed) throw new TypeError('Missing demo snapshot.');
    } else if (!validId(frame.gameId) || !int(frame.version) || !DIFFICULTIES.includes(frame.difficulty)
            || !['players','cells','tokens','legalMoves','allowedCommands','ranking'].every(key => list(frame[key]))) {
        throw new TypeError('Invalid demo snapshot.');
    }
    return value;
}
const TUTORIAL_COMMANDS = {
    SETUP: [], ROLL: ['ROLL'], CHOOSE_TOKEN: ['SELECT_TOKEN'],
    MOVE: ['ROLL','SELECT_TOKEN'], QUESTION: ['ANSWER','ACK'],
    SURPRISE: ['SELECT_TOKEN','ACK'], BLOCK_CAPTURE: ['SELECT_TOKEN'],
    FINISH: ['SELECT_TOKEN'], ACCESSIBILITY: []
};

/** Interactive demo driven exclusively by the server's TutorialController. */
export function mountTutorial(root, api, onFinish) {
    const ctx = screen(root, api, 'Tutorial');
    let receipt = null, stateUnknown = false, lastQuestion = null;
    function accept(value, expectedId = null) {
        const next = tutorialReceipt(value, expectedId);
        stopAccessibleFeedback();
        receipt = next;
        stateUnknown = false;
        if (receipt.state.step !== 'QUESTION') lastQuestion = null;
        if (receipt.demoSnapshot?.pending?.question) lastQuestion = receipt.demoSnapshot.pending.question;
        draw();
    }
    function start() {
        void ctx.run(async () => {
            accept(await ctx.request('/api/tutorial/start', 'POST', {}));
        }, {message: 'Starting tutorial…', onError: error => {
            if (uncertain(error)) { stateUnknown = true; draw(); }
        }});
    }
    function step(navigation, type = null, value = null) {
        if (ctx.busy || stateUnknown || !receipt || receipt.state.completed) return Promise.resolve(false);
        const frame = receipt.demoSnapshot;
        let command = null;
        if (type) {
            if (!TUTORIAL_COMMANDS[receipt.state.step].includes(type) || !frame.allowedCommands.includes(type)) return Promise.resolve(false);
            const actor = frame.pending?.actor ?? frame.activePlayer;
            if (!['RED','BLUE','GREEN','YELLOW'].includes(actor)) return Promise.resolve(false);
            if (type === 'SELECT_TOKEN' && !frame.legalMoves.some(move => move.tokenId === value)) return Promise.resolve(false);
            if (type === 'ANSWER' && (!int(value) || value > 3)) return Promise.resolve(false);
            command = {commandId: uuid(), expectedVersion: frame.version, actor, type, value, targetColor: null};
        } else if (!['NEXT','BACK','SKIP'].includes(navigation)
                || (navigation === 'NEXT' && !['SETUP','ACCESSIBILITY'].includes(receipt.state.step))) {
            return Promise.resolve(false);
        }
        return ctx.run(async () => {
            accept(await ctx.request('/api/tutorial/step','POST',
                {tutorialId: receipt.tutorialId, expectedVersion: frame.version, command, navigation}), receipt.tutorialId);
        }, {message: 'Updating tutorial…', onError: error => {
            if (uncertain(error) || error?.status === 409 || error instanceof TypeError) {
                stateUnknown = true;
                draw();
                announce(ctx, 'The demo state could not be confirmed. Restart the tutorial safely.');
            } else if (type === 'ANSWER') {
                draw();
            }
        }});
    }
    function draw() {
        renderInto(ctx.body, () => {
            if (!receipt || stateUnknown) {
                const section = panel(ctx.body, stateUnknown ? 'Restart tutorial' : 'Learn how to play');
                element(section,'p', stateUnknown
                    ? 'The last action may have reached the server. Restart to begin a fresh demo.'
                    : 'Play through nine guided steps in a separate demo game. Your real games and statistics are unchanged.');
                button(section, stateUnknown ? 'Restart tutorial' : 'Start tutorial', start);
                if (onFinish) button(section,'Return to menu', () => onFinish());
                return;
            }
            const {state, demoSnapshot: frame} = receipt;
            const index = STEPS.indexOf(state.step);
            const section = panel(ctx.body, STEP_NAMES[index]);
            const progress = element(section,'progress',undefined,'extras-progress');
            progress.max = STEPS.length;
            progress.value = state.completed && state.step === 'ACCESSIBILITY' ? STEPS.length : index + 1;
            progress.setAttribute('aria-label','Tutorial progress');
            element(section,'p',state.completed ? 'Tutorial ended' : 'Step ' + (index + 1) + ' of ' + STEPS.length);
            const instruction = element(section,'p',state.instruction);
            instruction.style.whiteSpace = 'pre-line';
            readButton(section, () => state.instruction);
            if (frame) {
                const allowed = new Set(state.completed ? [] : TUTORIAL_COMMANDS[state.step]
                    .filter(type => frame.allowedCommands.includes(type)));
                const scroll = element(section,'div',undefined,'extras-board-scroll');
                scroll.dataset.accessBoardScroll = '';
                const board = element(scroll,'div',undefined,'extras-board');
                board.dataset.accessBoard = '';
                renderBoard(board, {...frame, allowedCommands: [...allowed]}, ctx.access,
                    allowed.has('SELECT_TOKEN') ? id => { if (board.isConnected) void step(null,'SELECT_TOKEN',id); } : undefined);
                const last = frame.lastRoll;
                const roll = last?.roll ?? (Object.hasOwn(frame,'lastRoll') ? null : frame.roll);
                if (roll) renderDice(element(section,'div'),roll,ctx.access.reducedMotion,
                    {gameId:frame.gameId,eventId:last?.eventId,diceDifficulty:last?.diceDifficulty,settled:true});
                if (textValue(frame.notice)) element(section,'p',frame.notice);
                if (state.step === 'QUESTION' && lastQuestion) {
                    const questionHost = element(section,'div');
                    renderQuestion(questionHost, lastQuestion,
                        index => answerWithFocus(ctx, index, i => step(null,'ANSWER',i)),
                        {textPercent:100});
                    questionHost.querySelectorAll('button').forEach((node,i) => {
                        node.dataset.answerIndex = String(i);
                    });
                    if (frame.lastAnswer?.questionId === lastQuestion.id && allowed.has('ACK'))
                        renderAnswerFeedback(questionHost,frame.lastAnswer);
                    else if (!allowed.has('ANSWER'))
                        questionHost.querySelectorAll('button').forEach(node => {node.disabled = true;});
                    readButton(section, () => lastQuestion.text + '. ' + lastQuestion.options.join('. '));
                }
                const row = actions(section);
                if (allowed.has('ROLL')) button(row,'Roll dice',() => void step(null,'ROLL'));
                if (allowed.has('SELECT_TOKEN')) {
                    const counters = new Map();
                    for (const token of frame.tokens) {
                        const n = (counters.get(token.owner) ?? 0) + 1;
                        counters.set(token.owner,n);
                        if (frame.legalMoves.some(move => move.tokenId === token.tokenId))
                            button(row,'Select ' + title(token.owner) + ' ' + n,
                                () => void step(null,'SELECT_TOKEN',token.tokenId),
                                {key:'choose-token-' + token.tokenId});
                    }
                }
                if (allowed.has('ACK')) button(row,'Next',() => void step(null,'ACK'),{key:'answer-continue'});
                if (!state.completed && ['SETUP','ACCESSIBILITY'].includes(state.step)) {
                    if (state.step === 'ACCESSIBILITY') {
                        element(section,'p','Use accessibility settings to change text size, colors, motion and reading preferences.');
                        accessibilityShortcut(section, ctx);
                    }
                    button(row,'Next',() => void step('NEXT'));
                }
            }
            if (state.completed) {
                if (onFinish) button(section,'Return to menu',() => onFinish());
                button(section,'Restart tutorial',start);
            } else {
                const nav = actions(section);
                button(nav,'Back',() => void step('BACK'),{disabled:index === 0});
                button(nav,'Skip tutorial',() => {
                    if (root.ownerDocument.defaultView.confirm('Skip the remaining tutorial steps?')) void step('SKIP');
                });
            }
        });
        applyAccessProfile(root,ctx.access);
    }
    ctx.onAccess = draw;
    void ctx.run(async () => {
        ctx.setOwner(validateProfile(await ctx.request('/api/profile')).profileId);
        draw();
    });
    return ctx.handle;
}

const TOURNAMENT_STATES = ['CREATED','IN_PROGRESS','FINISHED'];
function tournamentSnapshot(value, expectedId = null) {
    if (!validId(value?.tournamentId) || (expectedId && value.tournamentId !== expectedId)
        || !TOURNAMENT_STATES.includes(value.status) || !DIFFICULTIES.includes(value.difficulty)
        || value.mode !== 'ONLINE' || !validId(value.hostProfileId)
        || !list(value.entrants) || value.entrants.length > 8 || !list(value.matches)
        || !list(value.finalRanking)) throw new TypeError('Invalid tournament response.');
    const entrants = value.entrants.map(validateProfile);
    const ids = new Set(entrants.map(p => p.profileId));
    const validRanking = (ranking, participants) => list(ranking) && new Set(ranking).size === ranking.length
        && ranking.every(id => participants.has(id));
    if (ids.size !== entrants.length || !validRanking(value.finalRanking,ids)
        || (value.status === 'FINISHED' ? value.finalRanking.length !== ids.size : value.finalRanking.length !== 0))
        throw new TypeError('Invalid tournament ranking.');
    const matchIds = new Set();
    for (const match of value.matches) {
        if (!validId(match?.matchId) || matchIds.has(match.matchId) || !list(match.profileIds)
            || match.profileIds.length < 1 || match.profileIds.length > 2
            || !validRanking(match.profileIds,ids) || !validRanking(match.ranking,new Set(match.profileIds))
            || typeof match.finished !== 'boolean' || (match.gameId != null && !validId(match.gameId))
            || (match.roomCode != null && !roomCode(match.roomCode))
            || (match.finished ? match.ranking.length !== match.profileIds.length : match.ranking.length > 0)
            || (match.finished && match.profileIds.length === 2 && !validId(match.gameId))
            || (value.status === 'FINISHED' && !match.finished)) throw new TypeError('Invalid tournament match.');
        matchIds.add(match.matchId);
    }
    if (value.status !== 'CREATED' && ids.size < 4) throw new TypeError('Not enough tournament entrants.');
    return value;
}
function bracketRounds(matches) {
    // The server returns matches ordered by round and slot. Group only real,
    // materialized matches; never invent winners, opponents or match IDs.
    const rounds = [], winnerRound = new Map();
    for (const match of matches) {
        const round = Math.max(0,...match.profileIds.map(id => winnerRound.get(id) ?? 0));
        (rounds[round] ??= []).push(match);
        if (match.finished) winnerRound.set(match.ranking[0],round + 1);
    }
    return rounds;
}

/** Online tournaments: invitations, registration, the real bracket and match-room handoff. */
export function mountTournament(root, api, onMatch) {
    const ctx = screen(root, api, 'Tournament');
    let profile = null, current = null, invite = null, poll = null;
    const POLL_BASE_MS = 6000, POLL_MAX_MS = 60000;
    let pollDelay = POLL_BASE_MS, polling = false, pollingAllowed = false, pollScope = 0;
    let selectedDifficulty = 'MEDIUM';
    const storageKey = () => 'tigger.tournament.id.' + profile.profileId;
    const inviteKey = id => 'tigger.tournament.invite.' + profile.profileId + '.' + id;
    const validInvite = code => typeof code === 'string' && /^[A-Za-z0-9_-]{24}$/.test(code);
    const isHost = () => current?.hostProfileId === profile?.profileId;
    const isEntrant = () => current?.entrants.some(p => p.profileId === profile.profileId);
    const route = () => '/api/tournaments/' + pathId(current.tournamentId);
    const name = id => current.entrants.find(p => p.profileId === id)?.name ?? 'Unknown entrant';
    function stopPoll() {
        pollingAllowed = false;
        pollScope++;
        if (poll !== null) { clearTimeout(poll); poll = null; }
    }
    ctx.onDestroy(stopPoll);
    function schedulePoll() {
        if (poll !== null || polling || !pollingAllowed || !current || !ctx.alive()
                || current.status === 'FINISHED') return;
        poll = setTimeout(pollOnce, pollDelay);
    }
    function accessLost(error) {
        return authFailure(error) || error?.status === 404 || error?.status === 410;
    }
    function discardTournamentAccess() {
        // A denied snapshot invalidates previously rendered controls and room
        // details. Keep the authenticated profile, but discard this bracket.
        if (current) {
            putStorage(inviteKey(current.tournamentId), null);
            putStorage(storageKey(), null);
        }
        setup();
        announce(ctx,'Tournament access was lost. Reopen it to continue.');
    }
    async function pollOnce() {
        poll = null;
        if (!pollingAllowed || !current || !ctx.alive()) return;
        if (ctx.busy || root.ownerDocument.visibilityState === 'hidden') { schedulePoll(); return; }
        const id = current.tournamentId, scope = pollScope, epoch = ctx.operationEpoch;
        // A foreground mutation, setup or navigation invalidates an older read.
        const stillCurrent = () => ctx.alive() && pollingAllowed && pollScope === scope
            && current?.tournamentId === id && !ctx.busy && ctx.operationEpoch === epoch;
        polling = true;
        try {
            const snapshot = await ctx.request('/api/tournaments/' + id);
            if (stillCurrent()) {
                accept(snapshot,id);
                pollDelay = POLL_BASE_MS;
            }
        } catch (error) {
            if (stillCurrent()) {
                if (accessLost(error)) {
                    discardTournamentAccess();
                } else {
                    // Transient or malformed responses do not end polling.
                    // Retry-After can influence the delay within a bounded range.
                    pollDelay = Math.min(POLL_MAX_MS, Math.max(pollDelay * 2,
                        Number.isFinite(error?.retryAfterMs) ? error.retryAfterMs : 0));
                }
            }
        } finally {
            polling = false;
            schedulePoll();
        }
    }
    function accept(value, expectedId = null, invitation = null) {
        const snapshot = tournamentSnapshot(value,expectedId);
        if (snapshot.hostProfileId !== profile.profileId && !snapshot.entrants.some(p => p.profileId === profile.profileId))
            throw new TypeError('Tournament membership is required.');
        if (invitation !== null && (!validInvite(invitation) || snapshot.hostProfileId !== profile.profileId))
            throw new TypeError('Invalid tournament invitation.');
        const changed = !same(current,snapshot);
        current = snapshot;
        putStorage(storageKey(),current.tournamentId);
        invite = isHost() ? invitation ?? getStorage(inviteKey(current.tournamentId)) : null;
        if (!validInvite(invite)) invite = null;
        if (invitation !== null) putStorage(inviteKey(current.tournamentId),invitation);
        if (changed || invitation !== null) draw();
        if (current.status === 'FINISHED') stopPoll();
        else {
            pollingAllowed = true;
            pollDelay = POLL_BASE_MS;
            schedulePoll();
        }
    }
    function refresh() {
        if (!current) return;
        const id = current.tournamentId;
        void ctx.run(async () => accept(await ctx.request('/api/tournaments/' + id),id),
            {message:'Refreshing tournament…',onError:error => {
                if (accessLost(error)) discardTournamentAccess();
            }});
    }
    function join(id, code) {
        if (ctx.busy || !validId(id) || !validInvite(code)) {
            if (!ctx.busy) announce(ctx,'Enter the tournament ID and full invitation code.');
            return;
        }
        void ctx.run(async () => accept(await ctx.request('/api/tournaments/' + id + '/join',
            'POST',{inviteCode:code}),id),{message:'Joining tournament…'});
    }
    function setup() {
        stopPoll();
        current = null;
        invite = null;
        renderInto(ctx.body,() => {
            const create = panel(ctx.body,'Create online tournament');
            const form = element(create,'form');
            const difficulty = select(form,'Difficulty','tournamentDifficulty',DIFFICULTIES,selectedDifficulty);
            element(form,'p','Invite 4–8 players, including yourself. The host starts the tournament and creates each match room.');
            submit(form,'Create tournament');
            form.addEventListener('submit',event => {
                event.preventDefault();
                if (ctx.busy) return;
                selectedDifficulty = difficulty.value;
                void ctx.run(async () => {
                    const result = await ctx.request('/api/tournaments','POST',{difficulty:selectedDifficulty});
                    accept(result?.tournament,null,result?.inviteCode);
                },{message:'Creating tournament…'});
            });
            const joinSection = panel(ctx.body,'Join a tournament');
            const joinForm = element(joinSection,'form');
            const id = field(joinForm,'Tournament ID','tournamentId',{maxLength:36});
            const code = field(joinForm,'Invitation code','inviteCode',{maxLength:24,sensitive:true});
            submit(joinForm,'Join tournament');
            joinForm.addEventListener('submit',event => {event.preventDefault(); join(id.value.trim(),code.value.trim());});
            const resumeSection = panel(ctx.body,'Resume a tournament');
            const resume = element(resumeSection,'form');
            const saved = getStorage(storageKey());
            const resumeId = field(resume,'Tournament ID','resumeTournamentId',
                {value:validId(saved) ? saved : '',maxLength:36});
            submit(resume,'Open tournament');
            resume.addEventListener('submit',event => {
                event.preventDefault();
                const value = resumeId.value.trim();
                if (!validId(value)) {announce(ctx,'Enter a valid tournament ID.');return;}
                void ctx.run(async () => accept(await ctx.request('/api/tournaments/' + value),value));
            });
        });
        applyAccessProfile(root,ctx.access);
    }
    function shareRoom(parent,code) {
        if (!roomCode(code)) return;
        element(parent,'p','Room code: ' + code);
        const url = new URL(root.ownerDocument.defaultView.location.href);
        url.search = '';
        url.hash = '';
        url.searchParams.set('room',code);
        const link = element(parent,'a','Open room in lobby');
        link.href = url.href;
    }
    function receiveRoom(receipt, match) {
        if (!roomCode(receipt?.code) || (match.roomCode && match.roomCode !== receipt.code)
                || (receipt.room?.code != null && receipt.room.code !== receipt.code))
            throw new TypeError('Invalid match room response.');
        const participant = match.profileIds.includes(profile.profileId);
        if (receipt.token == null) {
            if (!isHost() || participant) throw new TypeError('A participant requires a room seat.');
        } else {
            const profileToken = currentCredential(api,profile.profileId);
            if (!participant || !bearer(receipt.token) || receipt.token === profileToken
                || receipt.profileId !== profile.profileId
                || !['RED','BLUE'].includes(receipt.color) || !receipt.room) throw new TypeError('Invalid match seat.');
        }
        if (onMatch) return onMatch(receipt);
        // No callback supplied: retain tournament state and show the real room code.
        return acceptRoomWithoutCallback(receipt.code);
    }
    function acceptRoomWithoutCallback(code) {
        announce(ctx,'Match room: ' + code + '. Open it from the lobby.');
        // The next poll fetches the bound room.
    }
    function openMatch(match, create) {
        if (ctx.busy || !current || current.status !== 'IN_PROGRESS'
            || current.matches.find(m => !m.finished)?.matchId !== match.matchId) return;
        // Resolve the currently authorized match, not a detached card's old room reference.
        match = current.matches.find(m => m.matchId === match.matchId);
        if (!match || match.finished || create && !isHost()) return;
        const index = match.profileIds.indexOf(profile.profileId);
        if (!create && (index < 0 || !roomCode(match.roomCode))) return;
        const id = current.tournamentId;
        void ctx.run(async () => {
            let receipt;
            try {
                receipt = create
                    ? await ctx.request(route() + '/matches/' + pathId(match.matchId) + '/room','POST',{})
                    : await ctx.request('/api/rooms/' + match.roomCode + '/join','POST',{
                        player:{...profile,color:index === 0 ? 'RED' : 'BLUE',kind:'HUMAN',botLevel:null}
                    });
            } catch (error) {
                if (!accessLost(error)) throw error;
                // A failed room/match request is not evidence of lost tournament
                // membership. Verify the bracket itself before clearing anything.
                try {
                    const snapshot = await ctx.request('/api/tournaments/' + pathId(id));
                    if (!ctx.alive() || current?.tournamentId !== id) return;
                    accept(snapshot,id);
                    announce(ctx,'Match room is unavailable. The tournament remains accessible; use the refreshed bracket to continue.');
                } catch (verificationError) {
                    if (!ctx.alive() || current?.tournamentId !== id) return;
                    if (accessLost(verificationError)) discardTournamentAccess();
                    else announce(ctx,'Match room is unavailable. Tournament access could not be verified; refresh the bracket before retrying.');
                }
                return;
            }
            await receiveRoom(receipt,match);
        },{message:create ? 'Creating match room…' : 'Joining match room…',
            onError:error => {
                if (uncertain(error)) announce(ctx,'The room request may have reached the server. Refresh the bracket or reconnect from the lobby before retrying.');
            }});
    }
    function draw() {
        if (!current) {setup();return;}
        renderInto(ctx.body,() => {
            const overview = panel(ctx.body,'Tournament details');
            element(overview,'p',title(current.difficulty) + ' · ' + title(current.status));
            element(overview,'p','Host: ' + (current.entrants.find(p => p.profileId === current.hostProfileId)?.name
                ?? (isHost() ? profile.name : 'Awaiting registration')));
            const id = field(overview,'Tournament ID','activeTournamentId',{value:current.tournamentId});
            id.readOnly = true;
            if (isHost() && current.status === 'CREATED' && invite) {
                const code = field(overview,'Invitation code','activeInviteCode',{value:invite,sensitive:true});
                code.readOnly = true;
                element(overview,'p','Share the tournament ID and invitation code only with invited players.');
                if (!isEntrant()) button(overview,'Join as host',() => join(current.tournamentId,invite));
            } else if (isHost() && current.status === 'CREATED' && !isEntrant()) {
                const form = element(overview,'form');
                const code = field(form,'Invitation code','hostInviteCode',{maxLength:24,sensitive:true});
                submit(form,'Join as host');
                form.addEventListener('submit',event => {event.preventDefault();join(current.tournamentId,code.value.trim());});
            }
            const entrants = panel(ctx.body,'Entrants (' + current.entrants.length + '/8)');
            if (current.entrants.length) {
                const roster = element(entrants,'ul');
                for (const entrant of current.entrants)
                    element(roster,'li',entrant.name + (entrant.profileId === current.hostProfileId ? ' (host)' : '')
                        + (entrant.profileId === profile.profileId ? ' (you)' : ''));
            } else element(entrants,'p','Waiting for players to join.');
            if (isHost() && current.status === 'CREATED') {
                const ready = current.entrants.length >= 4 && isEntrant();
                button(entrants,'Start tournament',() => {
                    if (!ready || ctx.busy) return;
                    void ctx.run(async () => accept(await ctx.request(route() + '/start','POST',{}),current.tournamentId),
                        {message:'Starting tournament…'});
                },{disabled:!ready});
                if (!ready) element(entrants,'p','At least four entrants are required, including the host.');
            }
            if (current.matches.length) {
                const section = panel(ctx.body,'Tournament bracket');
                const bracket = element(section,'div',undefined,'extras-bracket');
                const next = current.status === 'IN_PROGRESS' ? current.matches.find(match => !match.finished) : null;
                for (const [index,matches] of bracketRounds(current.matches).entries()) {
                    if (!matches) continue;
                    const round = element(bracket,'section',undefined,'extras-round');
                    element(round,'h4','Round ' + (index + 1));
                    for (const match of matches) {
                        const card = element(round,'article',undefined,'extras-match');
                        card.dataset.next = String(match.matchId === next?.matchId);
                        element(card,'h4',match.profileIds.map(name).join(' vs '));
                        if (match.finished) element(card,'p',match.profileIds.length === 1
                            ? 'Bye — ' + name(match.ranking[0]) + ' advances'
                            : 'Winner: ' + name(match.ranking[0]));
                        else if (match.matchId === next?.matchId) {
                            element(card,'p','Next match');
                            if (match.roomCode) {
                                shareRoom(card,match.roomCode);
                                if (match.profileIds.includes(profile.profileId))
                                    button(card,'Join match',() => openMatch(match,false));
                            } else if (isHost()) button(card,'Create match room',() => openMatch(match,true));
                            else element(card,'p','Waiting for the host to create the room.');
                        } else element(card,'p','Waiting for the preceding match.');
                    }
                }
            }
            if (current.status === 'FINISHED') {
                const final = panel(ctx.body,'Final ranking');
                const ranking = element(final,'ol');
                current.finalRanking.forEach(id => element(ranking,'li',name(id)));
            }
            const row = actions(ctx.body);
            button(row,'Refresh tournament',() => refresh());
            button(row,'Create or join another tournament',setup);
        });
        applyAccessProfile(root,ctx.access);
    }
    ctx.onAccess = () => {applyAccessProfile(root,ctx.access);};
    void ctx.run(async () => {
        profile = validateProfile(await ctx.request('/api/profile'));
        ctx.setOwner(profile.profileId);
        setup();
    });
    return ctx.handle;
}
