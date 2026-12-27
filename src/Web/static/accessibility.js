// Shared web accessibility settings. No gameplay rules or networking live here.
const KEY = 'tigger.accessibility';
const VERSION = '1';
const TEXT_SIZES = [100, 125, 150, 175, 200];
const BOARD_SIZES = [100, 125, 150, 200];
const COLORS = ['STANDARD', 'PROTAN', 'DEUTAN', 'TRITAN', 'MONOCHROME'];
const FLAGS = ['highContrast', 'narration', 'sound', 'reducedMotion', 'keyboardHints'];
const DEFAULT = Object.freeze({
    textPercent: 100, boardPercent: 100, colorMode: 'STANDARD',
    highContrast: false, narration: false, sound: false, reducedMotion: false,
    keyboardHints: false, timingMode: 'STANDARD'
});
const PLAYERS = ['RED', 'BLUE', 'GREEN', 'YELLOW'];
const PALETTES = {
    STANDARD: ['#d94a4a', '#4387de', '#49a659', '#f5d04f'],
    PROTAN: ['#d55e00', '#0072b2', '#009e73', '#f0e442'],
    DEUTAN: ['#e69f00', '#0072b2', '#cc79a7', '#56b4e9'],
    TRITAN: ['#d55e00', '#009e73', '#cc79a7', '#f0e442'],
    MONOCHROME: ['#4b4b4b', '#858585', '#bdbdbd', '#f2f2f2']
};
let current = DEFAULT;
let activeRoot;
let live;
let availability;
let storageWarning = '';
let audioContext;
let audioError = '';
const tones = new Set();
let gameId;
let boundGameId;
let previousRoot;
let lastVersion = -1;
let lastState = '';
let lastSnapshot;
let confirmedFeedbackId;
const seen = new Set();
const retiredGames = new Set();

function checked(profile) {
    if (!profile || !TEXT_SIZES.includes(profile.textPercent)
            || !BOARD_SIZES.includes(profile.boardPercent)
            || !COLORS.includes(profile.colorMode)
            || !FLAGS.every(key => typeof profile[key] === 'boolean')
            || !['STANDARD', 'FLEXIBLE'].includes(profile.timingMode)) {
        throw new TypeError('Invalid accessibility profile.');
    }
    // Whitelist the same fields as the Java record; never persist unrelated user data.
    return Object.freeze(Object.fromEntries(Object.keys(DEFAULT).map(key => [key, profile[key]])));
}

// Device-local settings before sign-in; signed-in profiles have isolated local keys.
// The profile screen supplies its verified profileId (never its bearer token).
function preferenceKey(profileId) {
    if (profileId == null) return KEY;
    if (typeof profileId !== 'string' || !profileId.trim()) throw new TypeError('Invalid profile ID.');
    return KEY + '.profile.' + encodeURIComponent(profileId);
}
export function loadAccessProfile(profileId = null) {
    const key = preferenceKey(profileId);
    try {
        const raw = globalThis.localStorage.getItem(key);
        if (raw === null) {
            storageWarning = '';
            return {...DEFAULT};
        }
        const stored = JSON.parse(raw);
        if (stored?.version !== VERSION) throw new Error('Unsupported preference version.');
        const profile = checked(stored);
        storageWarning = '';
        return {...profile};
    } catch {
        storageWarning = 'Unable to load accessibility preferences. Using defaults.';
        console.warn(storageWarning);
        return {...DEFAULT};
    }
}

export function saveAccessProfile(profile, profileId = null) {
    const key = preferenceKey(profileId);
    const validated = checked(profile);
    try {
        globalThis.localStorage.setItem(key, JSON.stringify({version: VERSION, ...validated}));
        storageWarning = '';
        return true;
    } catch {
        storageWarning = 'Unable to save accessibility preferences. Changes are not saved for next time.';
        console.warn(storageWarning);
        refreshAvailability();
        return false;
    }
}

// Board renderer can use the palette variables or mark HTML tokens with data-access-token,
// data-player-color="RED|BLUE|GREEN|YELLOW"; SVG fill targets use data-access-fill.
// Put the SVG/DOM board at data-access-board inside a data-access-board-scroll wrapper.
// Text and control styles use relative units, so repeated application never accumulates scale.
const CSS = `
[data-tigger-access] { font-size: var(--tigger-text-size, 100%); }
[data-tigger-access] :is(button,input,select,textarea) { font: inherit; }
[data-tigger-access] :is([data-access-text], [data-access-question]) {
    min-width: 0; overflow-wrap: anywhere; white-space: normal;
}
[data-tigger-access] [data-access-board-scroll] { overflow: auto; max-width: 100%; min-width: 0; }
[data-tigger-access] [data-access-board] { zoom: var(--tigger-board-zoom, 1); }
[data-tigger-access] :focus-visible {
    outline: 3px solid var(--tigger-focus, #ffcd77); outline-offset: 3px;
}
[data-tigger-access] [data-player-color="RED"] { --tigger-player-color: var(--tigger-player-red); --token-shape: circle(48%); --token-pattern: repeating-linear-gradient(45deg,transparent 0 5px,#0004 5px 7px); }
[data-tigger-access] [data-player-color="BLUE"] { --tigger-player-color: var(--tigger-player-blue); --token-shape: inset(3%); --token-pattern: repeating-linear-gradient(0deg,transparent 0 5px,#0004 5px 7px); }
[data-tigger-access] [data-player-color="GREEN"] { --tigger-player-color: var(--tigger-player-green); --token-shape: polygon(50% 0,100% 100%,0 100%); --token-pattern: repeating-linear-gradient(90deg,transparent 0 5px,#0004 5px 7px); }
[data-tigger-access] [data-player-color="YELLOW"] { --tigger-player-color: var(--tigger-player-yellow); --token-shape: polygon(50% 0,100% 50%,50% 100%,0 50%); --token-pattern: radial-gradient(#0005 1px,transparent 2px); }
[data-tigger-access] [data-access-token] { background: var(--token-pattern), var(--tigger-player-color); background-size: 8px 8px,auto; clip-path: var(--token-shape); }
[data-tigger-access] [data-access-fill] { fill: var(--tigger-player-color); }
[data-tigger-access][data-high-contrast="true"] { color: #fff; background: #000; color-scheme: dark; --tigger-focus: #ffef00; }
[data-tigger-access][data-high-contrast="true"] :is(button,input,select,textarea,fieldset,dialog,[data-access-surface]) {
    color: #fff; background-color: #000; border-color: #fff; box-shadow: none;
}
[data-tigger-access][data-high-contrast="true"] a { color: #ffef00; }
[data-tigger-access][data-high-contrast="true"] [data-access-token] { filter: drop-shadow(0 0 1px white); }
[data-tigger-access][data-reduced-motion="true"] *, [data-tigger-access][data-reduced-motion="true"] *::before,
[data-tigger-access][data-reduced-motion="true"] *::after {
    animation-duration: 0.001ms !important; animation-iteration-count: 1 !important;
    transition-duration: 0.001ms !important; scroll-behavior: auto !important;
}
.tigger-access-settings { display: grid; gap: .75em; min-width: 0; max-width: 100%; }
.tigger-access-settings label { display: flex; flex-wrap: wrap; gap: .5em; align-items: center; }
.tigger-access-settings fieldset { display: grid; gap: .6em; min-width: 0; margin: 0; padding: .9em; }
.tigger-access-settings select { max-width: 100%; }
.tigger-access-settings .access-preview[data-high-contrast="false"] { color: #f7f6f8; background: #253047; color-scheme: dark; }
.tigger-access-settings .access-preview { border: 1px solid currentColor; border-radius: .55em; padding: .7em; }
.tigger-access-settings .access-tokens { display: flex; gap: .6em; width: max-content; padding: .25em; }
.tigger-access-settings .access-token-example { display: grid; gap: .3em; text-align: center; }
.tigger-access-settings .access-token-example span { width: 1.8em; height: 1.8em; justify-self: center; }
.tigger-access-settings .access-actions { display: flex; flex-wrap: wrap; gap: .5em; }
.tigger-access-settings .access-actions button { padding: .55em .9em; }
`;

function installStyle(document) {
    if (document.getElementById('tigger-access-style')) return;
    const style = document.createElement('style');
    style.id = 'tigger-access-style';
    style.textContent = CSS;
    document.head.append(style);
}

function visual(root, profile, preview = false) {
    installStyle(root.ownerDocument);
    root.dataset.tiggerAccess = '';
    root.dataset.highContrast = String(profile.highContrast);
    root.dataset.reducedMotion = String(profile.reducedMotion);
    root.dataset.colorMode = profile.colorMode;
    root.dataset.keyboardHints = String(profile.keyboardHints);
    root.dataset.timingMode = profile.timingMode;
    root.style.setProperty('--tigger-text-size', preview ? `${16 * profile.textPercent / 100}px` : `${profile.textPercent}%`);
    root.style.setProperty('--tigger-board-zoom', String(profile.boardPercent / 100));
    PLAYERS.forEach((color, i) => root.style.setProperty(`--tigger-player-${color.toLowerCase()}`, PALETTES[profile.colorMode][i]));
}

function element(document, tag, text) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    return node;
}

const keyHints = 'Keyboard: Tab and Shift+Tab move focus; Enter or Space activates buttons.';

function ensureStatus(root) {
    live = root.querySelector('[data-access-live]');
    if (!live) {
        live = element(root.ownerDocument, 'p');
        live.dataset.accessLive = '';
        live.setAttribute('role', 'status');
        live.setAttribute('aria-live', 'polite');
        live.setAttribute('aria-atomic', 'true');
        root.append(live);
    }
    availability = root.querySelector('[data-access-availability]');
    if (!availability) {
        availability = element(root.ownerDocument, 'p');
        availability.dataset.accessAvailability = '';
        availability.setAttribute('role', 'status');
        root.append(availability);
    }
    let hints = root.querySelector('[data-access-key-hints]');
    if (!hints) {
        hints = element(root.ownerDocument, 'p', keyHints);
        hints.dataset.accessKeyHints = '';
        root.append(hints);
    }
    hints.hidden = !current.keyboardHints;
}

function synthesis() {
    return typeof globalThis.SpeechSynthesisUtterance === 'function'
        && globalThis.speechSynthesis ? globalThis.speechSynthesis : null;
}
function englishVoice(engine) {
    return voicesFor(engine)?.find(voice => /^en(?:-|_|$)/i.test(voice.lang)) || null;
}
function voicesFor(engine) {
    try { return Array.from(engine.getVoices()); } catch { return null; }
}

let speechError = '';
let speechCancellationFailed = false;
let speechEpoch = 0;
function refreshAvailability() {
    if (!availability?.isConnected) return;
    const messages = [];
    if (storageWarning) messages.push(storageWarning);
    if (speechCancellationFailed) {
        messages.push('Previous English narration could not be stopped. New narration is unavailable until cancellation succeeds.');
    }
    if (current.narration && !speechCancellationFailed) {
        const engine = synthesis();
        if (!engine || !voicesFor(engine) || (voicesFor(engine)?.length && !englishVoice(engine))) {
            messages.push('English narration is unavailable. On-screen text remains available.');
        } else if (speechError) messages.push(speechError);
    }
    if (current.sound) {
        if (!(globalThis.AudioContext || globalThis.webkitAudioContext)) messages.push('Sound is unavailable in this browser.');
        else if (audioError) messages.push(audioError);
        else if (!audioContext || audioContext.state !== 'running') messages.push('Sound starts after your next interaction.');
    }
    const message = messages.join(' ');
    if (availability.textContent !== message) availability.textContent = message;
}

function unlockAudio(event) {
    if (!event.isTrusted || !current.sound) return;
    const Audio = globalThis.AudioContext || globalThis.webkitAudioContext;
    if (!Audio) return refreshAvailability();
    try {
        if (!audioContext || audioContext.state === 'closed') audioContext = new Audio();
        const context = audioContext;
        Promise.resolve(context.resume()).then(() => {
            if (audioContext !== context) return;
            audioError = '';
            refreshAvailability();
        }).catch(() => {
            if (audioContext !== context) return;
            audioError = 'Sound could not start. On-screen feedback remains available.';
            refreshAvailability();
        });
    } catch {
        audioError = 'Sound is unavailable. On-screen feedback remains available.';
        refreshAvailability();
    }
}

function cancelSpeech() {
    speechEpoch++;
    const engine = synthesis();
    if (!engine) return !speechCancellationFailed;
    try {
        engine.cancel();
        speechCancellationFailed = false;
        return true;
    } catch {
        speechCancellationFailed = true;
        return false;
    }
}

function stopTones() {
    for (const tone of tones) {
        try { tone.stop(); } catch { /* already ended */ }
    }
    tones.clear();
}

export function stopAccessibleFeedback() {
    cancelSpeech();
    stopTones();
    const context = audioContext;
    audioContext = undefined;
    if (context && context.state !== 'closed') {
        try { Promise.resolve(context.close()).catch(() => {}); } catch { /* no active audio device */ }
    }
    if (activeRoot) {
        activeRoot.removeEventListener('pointerdown', unlockAudio, true);
        activeRoot.removeEventListener('keydown', unlockAudio, true);
    }
    synthesis()?.removeEventListener?.('voiceschanged', refreshAvailability);
    if (gameId !== undefined) retiredGames.add(gameId);
    if (activeRoot) previousRoot = activeRoot;
    if (live) live.textContent = '';
    if (availability) availability.textContent = '';
    activeRoot = live = availability = undefined;
    gameId = boundGameId = undefined;
    lastVersion = -1;
    lastState = '';
    lastSnapshot = confirmedFeedbackId = undefined;
    seen.clear();
}

// Call with the authoritative game ID when mounting/reconnecting the game screen.
// Applying settings on the existing screen without an ID keeps that binding.
export function applyAccessProfile(root, profile, activeGameId = undefined) {
    const next = checked(profile);
    if (!root?.ownerDocument) throw new TypeError('Accessibility root is required.');
    if (activeGameId !== undefined && (typeof activeGameId !== 'string' || !activeGameId)) {
        throw new TypeError('Invalid active game ID.');
    }
    if (activeRoot && activeRoot !== root) stopAccessibleFeedback();
    if (!activeRoot && previousRoot !== root) retiredGames.clear();
    if (activeGameId !== undefined) {
        if (gameId !== undefined && gameId !== activeGameId) {
            retiredGames.add(gameId);
            cancelSpeech();
            stopTones();
            gameId = undefined;
            lastVersion = -1;
            lastState = '';
            lastSnapshot = confirmedFeedbackId = undefined;
            seen.clear();
            if (live) live.textContent = '';
        }
        boundGameId = activeGameId;
        // An explicitly authorized reconnect may resume a previously retired game.
        retiredGames.delete(activeGameId);
    }
    if (!next.narration) cancelSpeech();
    if (!next.sound) stopTones();
    if (next.narration !== current.narration) speechError = '';
    if (next.sound !== current.sound) audioError = '';
    current = next;
    activeRoot = root;
    visual(root, current);
    ensureStatus(root);
    root.addEventListener('pointerdown', unlockAudio, true);
    root.addEventListener('keydown', unlockAudio, true);
    synthesis()?.addEventListener?.('voiceschanged', refreshAvailability);
    refreshAvailability();
    return {...current};
}

// Settings edit a draft only. The owner applies/saves the selected profile in onApply.
export function mountAccessibility(root, profile, onApply) {
    let baseline = checked(profile);
    if (typeof onApply !== 'function') throw new TypeError('Apply action is required.');
    const doc = root.ownerDocument;
    // Also install the scoped styles when the settings page is mounted on its own.
    installStyle(doc);
    const form = element(doc, 'form');
    form.className = 'tigger-access-settings';
    form.append(element(doc, 'h2', 'Accessibility'));
    const fields = element(doc, 'fieldset');
    fields.append(element(doc, 'legend', 'Personal preferences'));
    const controls = new Map();
    function addControl(label, key, choices, captions = {}) {
        const row = element(doc, 'label', label);
        const select = element(doc, 'select');
        select.name = key;
        for (const choice of choices) {
            const option = element(doc, 'option', captions[choice] ?? String(choice));
            option.value = String(choice);
            select.append(option);
        }
        row.append(select);
        fields.append(row);
        controls.set(key, select);
    }
    function addCheck(label, key) {
        const row = element(doc, 'label');
        const input = element(doc, 'input');
        input.type = 'checkbox';
        input.name = key;
        row.append(input, doc.createTextNode(label));
        fields.append(row);
        controls.set(key, input);
    }
    const percents = Object.fromEntries(TEXT_SIZES.map(size => [size, size + '%']));
    addControl('Text Size', 'textPercent', TEXT_SIZES, percents);
    addControl('Game Scaling', 'boardPercent', BOARD_SIZES, percents);
    addControl('Color Vision', 'colorMode', COLORS, {
        STANDARD: 'Standard', PROTAN: 'Protan', DEUTAN: 'Deutan', TRITAN: 'Tritan', MONOCHROME: 'Monochrome'
    });
    addCheck('High Contrast', 'highContrast');
    addCheck('Screen Narration', 'narration');
    addCheck('Sounds', 'sound');
    addCheck('Reduced Motion', 'reducedMotion');
    addCheck('Keyboard Hints', 'keyboardHints');
    addCheck('Flexible Timing', 'timingMode');
    form.append(fields);

    const preview = element(doc, 'section');
    preview.className = 'access-preview';
    preview.setAttribute('aria-label', 'Accessibility preview');
    preview.append(element(doc, 'h3', 'Preview'), element(doc, 'p', 'Choose one of your highlighted tokens.'));
    const boardScroll = element(doc, 'div');
    boardScroll.dataset.accessBoardScroll = '';
    boardScroll.tabIndex = 0;
    boardScroll.setAttribute('aria-label', 'Scrollable board preview');
    const tokens = element(doc, 'div');
    tokens.className = 'access-tokens';
    tokens.dataset.accessBoard = '';
    PLAYERS.forEach((color, i) => {
        const token = element(doc, 'div', String(i + 1));
        token.className = 'access-token-example';
        token.dataset.playerColor = color;
        token.setAttribute('aria-label', color.toLowerCase() + ' token ' + (i + 1));
        const shape = element(doc, 'span');
        shape.dataset.accessToken = '';
        shape.setAttribute('aria-hidden', 'true');
        token.prepend(shape);
        tokens.append(token);
    });
    boardScroll.append(tokens);
    preview.append(boardScroll);
    const summary = element(doc, 'p');
    preview.append(summary);
    form.append(preview);
    const message = element(doc, 'p');
    message.setAttribute('role', 'status');
    form.append(message);
    const actions = element(doc, 'div');
    actions.className = 'access-actions';
    const cancel = element(doc, 'button', 'Cancel');
    cancel.type = 'button';
    const apply = element(doc, 'button', 'Apply');
    apply.type = 'submit';
    actions.append(cancel, apply);
    form.append(actions);
    root.replaceChildren(form);

    function draft() {
        const next = {};
        for (const [key, control] of controls) {
            if (key === 'timingMode') next[key] = control.checked ? 'FLEXIBLE' : 'STANDARD';
            else if (FLAGS.includes(key)) next[key] = control.checked;
            else if (key.endsWith('Percent')) next[key] = Number(control.value);
            else next[key] = control.value;
        }
        return checked(next);
    }
    function refresh() {
        const next = draft();
        visual(preview, next, true);
        summary.textContent = [
            'Narration: ' + (next.narration ? 'On' : 'Off'),
            'Sounds: ' + (next.sound ? 'On' : 'Off'),
            'Reduced motion: ' + (next.reducedMotion ? 'On' : 'Off'),
            'Timing: ' + (next.timingMode === 'FLEXIBLE' ? 'Flexible (pause rules apply)' : 'Standard'),
            next.keyboardHints ? keyHints : ''
        ].filter(Boolean).join(' | ');
    }
    function restore() {
        for (const [key, control] of controls) {
            if (key === 'timingMode') control.checked = baseline.timingMode === 'FLEXIBLE';
            else if (FLAGS.includes(key)) control.checked = baseline[key];
            else control.value = String(baseline[key]);
        }
        refresh();
    }
    restore();
    form.addEventListener('change', refresh);
    function revert() {
        restore();
        message.textContent = 'Unapplied changes discarded.';
    }
    cancel.addEventListener('click', revert);
    form.addEventListener('keydown', event => {
        if (event.key === 'Escape' && event.target.tagName !== 'SELECT') {
            event.preventDefault();
            revert();
        }
    });
    form.addEventListener('submit', event => {
        event.preventDefault();
        const next = draft();
        try {
            if (onApply({...next}) === false) throw new Error('Could not apply preferences.');
            baseline = next;
            message.textContent = 'Accessibility preferences applied.';
            if (current.sound) unlockAudio(event);
        } catch {
            message.textContent = 'Unable to apply accessibility preferences.';
        }
    });
    return () => form.remove();
}

export function narrate(text) {
    if (!activeRoot || typeof text !== 'string' || !text.trim()) return;
    ensureStatus(activeRoot);
    // Callers deduplicate by event identity, not by text. Replacing the text node
    // also produces a live-region mutation for two distinct identical messages.
    live.textContent = '';
    live.textContent = text;
    if (!current.narration) return;
    const engine = synthesis();
    if (!engine) return refreshAvailability();
    const voices = voicesFor(engine);
    const voice = englishVoice(engine);
    if (!voices || (voices.length && !voice)) return refreshAvailability();
    try {
        if (!cancelSpeech()) {
            refreshAvailability();
            return;
        }
        refreshAvailability();
        stopTones();
        const utterance = new globalThis.SpeechSynthesisUtterance(text);
        utterance.lang = voice?.lang || 'en-US';
        if (voice) utterance.voice = voice;
        const epoch = speechEpoch;
        utterance.onstart = () => {
            if (epoch !== speechEpoch) return;
            speechError = ''; refreshAvailability();
        };
        utterance.onerror = event => {
            if (epoch !== speechEpoch) return;
            if (event.error === 'interrupted' || event.error === 'canceled') return;
            speechError = 'English narration could not play. On-screen text remains available.';
            refreshAvailability();
        };
        engine.speak(utterance);
    } catch {
        speechError = 'English narration could not play. On-screen text remains available.';
        refreshAvailability();
    }
}

// Short original sine-wave cues; no external audio or copyrighted recordings.
// Only the authoritative event handler calls this; a user gesture unlocks the context.
const CUES = {
    TURN_CHANGED: [440], CAPTURE: [520, 330], GAME_FINISHED: [440, 550, 660],
    FINISH_TOKEN: [440, 660], ANSWERED: [520, 660], INCORRECT: [440, 260]
};
export function playSound(eventKind, correct) {
    const engine = synthesis();
    if (!activeRoot || !current.sound || !audioContext || audioContext.state !== 'running'
            || (current.narration && (engine?.speaking || engine?.pending))) return;
    const key = eventKind === 'ANSWERED' && correct === false ? 'INCORRECT' : eventKind;
    if (!Object.hasOwn(CUES, key)) return;
    const cue = CUES[key];
    try {
        stopTones();
        const start = audioContext.currentTime + 0.01;
        cue.forEach((frequency, index) => {
            const oscillator = audioContext.createOscillator();
            const gain = audioContext.createGain();
            const at = start + index * 0.13;
            oscillator.type = 'sine';
            oscillator.frequency.value = frequency;
            gain.gain.setValueAtTime(0, at);
            gain.gain.linearRampToValueAtTime(0.08, at + 0.02);
            gain.gain.linearRampToValueAtTime(0, at + 0.12);
            oscillator.connect(gain);
            gain.connect(audioContext.destination);
            tones.add(oscillator);
            oscillator.onended = () => { tones.delete(oscillator); oscillator.disconnect(); gain.disconnect(); };
            oscillator.start(at);
            oscillator.stop(at + 0.13);
        });
    } catch {
        stopTones();
        audioError = 'Sound could not play. On-screen feedback remains available.';
        refreshAvailability();
    }
}

function player(snapshot, color) {
    if (!color) return '';
    const name = snapshot.players?.find(person => person.color === color)?.name;
    return name ? `${name} (${color})` : color;
}
function questionText(question) {
    if (!question || !Array.isArray(question.options)) return '';
    return [question.text, ...question.options.map((option, i) => `Option ${i + 1}: ${option}`)].join('. ');
}
function answerText(answer) {
    return typeof answer?.correct === 'boolean' ? (answer.correct ? 'Answer correct.' : 'Answer incorrect.') : '';
}
function sameAnswer(left, right) {
    return !!left && !!right && ['questionId', 'selectedIndex', 'correctIndex', 'correct', 'movementDelta']
        .every(key => left[key] === right[key]);
}

function currentAnswerFeedback(snapshot, events) {
    const pending = snapshot.pending;
    const answer = snapshot.lastAnswer;
    const id = snapshot.lastAnswerEventId;
    if (!id || !pending?.requiresAck || pending.type !== 'QUESTION' || !answer) return false;
    const prior = lastSnapshot?.pending;
    const sameOccurrence = !!pending.eventId && prior?.eventId === pending.eventId;
    if (events.some(event => event?.eventId === id && (event.kind !== 'ANSWERED'
        || event.actor !== pending.actor || !sameAnswer(event.answer, answer)))) return false;
    if (sameOccurrence && (prior.actor !== pending.actor || prior.type !== 'QUESTION'
        || (prior.question && prior.question.id !== answer.questionId))) return false;
    if (sameOccurrence && prior.requiresAck && confirmedFeedbackId === id
        && sameAnswer(lastSnapshot.lastAnswer, answer)) return true;
    if (lastSnapshot?.lastAnswerEventId === id && (!sameOccurrence || !prior.requiresAck)) return false;
    if (pending.question) return pending.question.id === answer.questionId;
    return !!(sameOccurrence && !prior.requiresAck && prior.question?.id === answer.questionId);
}

// Online instructions come from the same permissions as the game controls,
// never from remote notice text or the nominal turn owner alone.
function onlinePermissions(snapshot, online) {
    if (!online) return null;
    const actor = snapshot.pending?.actor ?? snapshot.activePlayer;
    const authorized = online.connected === true && actor === online.seatColor
        && !!online.profileId && snapshot.players?.some(person => person.color === actor
            && person.kind === 'HUMAN' && person.profileId === online.profileId)
        && !snapshot.paused && !snapshot.abandoned && snapshot.phase !== 'GAME_FINISHED';
    return {actor, authorized, connected: online.connected === true,
        can: type => !!authorized && (snapshot.allowedCommands || []).includes(type)
            && online.canCommand?.(type) === true};
}

// Notices mix outcomes and imperatives. Only explicitly understood outcome
// sentences are replayed online; unknown server text is not a trusted instruction.
function onlineNotice(message) {
    const outcomes = [
        'Third consecutive six: turn cancelled.', 'The special roll has no legal moves.',
        'No opponent has an eligible token.', 'The surprise ends without movement.',
        'The selected opponent has no eligible tokens.', 'The question bank is unavailable.',
        'No question is available at this level.',
        'The movement effect could not be applied.', 'The token remains in its current position.',
        'Surprise: the token goes directly to finish.', 'Surprise: the token returns to its castle.',
        'Surprise: an immediate UltraBoost turn is queued.'
    ];
    const text = typeof message === 'string' ? message : '';
    const result = outcomes.filter(sentence => text.includes(sentence));
    if (text.includes('Surprise: choose an opponent to move backward.')) result.push('Surprise: an opponent may move backward.');
    if (text.includes('Surprise: move backward up to three steps.')) result.push('Surprise: a backward movement effect.');
    if (text.includes('Surprise: your next turn will be skipped.')) result.push('Surprise: the affected player will skip their next turn.');
    return result.join(' ');
}
function stateText(snapshot, answerFeedback = false, permissions = null) {
    if (snapshot.abandoned) return 'Game abandoned.';
    if (snapshot.phase === 'GAME_FINISHED' || snapshot.ranking?.length === snapshot.players?.length && snapshot.ranking?.length) {
        return 'Game finished. ' + (snapshot.ranking || []).map((color, i) => `Place ${i + 1}: ${player(snapshot, color)}`).join('. ');
    }
    if (snapshot.paused) return 'Game paused.';
    if (permissions && !permissions.connected) return 'Connection unavailable. Waiting for current game state.';
    const active = player(snapshot, permissions?.actor ?? snapshot.activePlayer);
    const parts = active ? [permissions && !permissions.authorized
        ? `Waiting for ${active}.` : `Current player: ${active}.`] : [];
    const can = type => !permissions || permissions.can(type);
    if (snapshot.roll) {
        parts.push(`Dice: ${snapshot.roll.regular}` + (snapshot.roll.multiplier != null ? `, multiplier ${snapshot.roll.multiplier}` : '') + '.');
    }
    if (snapshot.pending?.question && can('ANSWER')) parts.push(questionText(snapshot.pending.question));
    if (answerFeedback && typeof snapshot.lastAnswer?.correct === 'boolean') {
        parts.push(answerText(snapshot.lastAnswer));
    }
    const commands = {
        ROLL: 'Roll the dice.', SPECIAL_ROLL: 'Roll the special dice.',
        SELECT_TOKEN: 'Choose an available token.', ANSWER: 'Choose an answer.',
        SELECT_OPPONENT: 'Choose an opponent.', OPPONENT_ROLL: 'Roll for the opponent.',
        SELECT_OPPONENT_TOKEN: 'Choose an opponent token.', ACK: 'Continue.'
    };
    const instructions = (snapshot.allowedCommands || []).filter(command => Object.hasOwn(commands, command) && can(command)).map(command => commands[command]);
    if (instructions.length) parts.push(instructions.join(' '));
    else if (permissions?.authorized) parts.push('Waiting for the current action to finish.');
    else if (!permissions && !snapshot.pending?.question && snapshot.phase) {
        parts.push('Phase: ' + snapshot.phase.replaceAll('_', ' ').toLowerCase() + '.');
    }
    if (snapshot.legalMoves?.length && can('SELECT_TOKEN')) {
        parts.push('Available tokens: ' + [...new Set(snapshot.legalMoves.map(move => move.tokenId))].join(', ') + '.');
    }
    if (permissions?.can('SELECT_OPPONENT_TOKEN') && snapshot.pending?.eligibleTokenIds?.length)
        parts.push('Available opponent tokens: ' + snapshot.pending.eligibleTokenIds.join(', ') + '.');
    if (permissions?.can('SELECT_OPPONENT') && snapshot.pending?.opponents?.length)
        parts.push('Available opponents: ' + snapshot.pending.opponents.map(color => player(snapshot, color)).join(', ') + '.');
    if (snapshot.notice) parts.push(permissions ? onlineNotice(snapshot.notice) : snapshot.notice);
    return parts.filter(Boolean).join(' ');
}
function eventText(snapshot, event, permissions) {
    switch (event.kind) {
        case 'TURN_CHANGED': return `Turn: ${player(snapshot, event.actor)}.`;
        case 'QUESTION_SHOWN':
            return snapshot.pending?.question?.id === event.questionId
                && (!permissions || (permissions.can('ANSWER') && event.actor === permissions.actor
                    && event.eventId === snapshot.pending.eventId))
                ? questionText(snapshot.pending.question)
                : event.actor ? `A question was presented to ${player(snapshot, event.actor)}.` : 'A question was presented.';
        case 'ANSWERED': return answerText(event.answer);
        case 'PAUSED': return 'Game paused.';
        case 'RESUMED': return 'Game resumed.';
        case 'GAME_FINISHED': return stateText(snapshot);
        case 'ABANDONED': return 'Game abandoned.';
        default:
            if (!permissions) return typeof event.message === 'string' ? event.message : '';
            switch (event.kind) {
                case 'DICE': {
                    const result = snapshot.lastRoll?.eventId === event.eventId ? snapshot.lastRoll.roll?.regular : null;
                    return `${player(snapshot, event.actor) || 'A player'} rolled the dice${result != null ? ': ' + result : ''}.`;
                }
                case 'MOVE': return event.tokenId == null ? 'A token moved.' : `Token ${event.tokenId} moved.`;
                case 'CAPTURE': return event.tokenId == null ? 'A token was captured.' : `Token ${event.tokenId} captured.`;
                case 'FINISH_TOKEN': return 'Token finished.';
                case 'SURPRISE': return onlineNotice(event.message) || 'A surprise was triggered.';
                case 'NOTICE': return onlineNotice(event.message) || 'Game status updated.';
                default: return '';
            }
    }
}

// Initial/reconnected snapshots announce current state, not the entire replay.
// Each subsequent authoritative event is consumed at most once; timer-only updates
// never enter the state signature. Gap recovery uses the latest state and last answer.
export function onAccessibleSnapshot(snapshot, events = [], {announcement, online} = {}) {
    if (!activeRoot || !snapshot?.gameId || !Number.isSafeInteger(snapshot.version)) return;
    if (boundGameId !== undefined && snapshot.gameId !== boundGameId) return;
    if (retiredGames.has(snapshot.gameId)) return;
    if (snapshot.gameId !== gameId) {
        if (gameId !== undefined) retiredGames.add(gameId);
        cancelSpeech();
        stopTones();
        gameId = snapshot.gameId;
        lastVersion = -1;
        seen.clear();
        lastState = '';
        lastSnapshot = confirmedFeedbackId = undefined;
    }
    if (snapshot.version < lastVersion) return;
    const initial = lastVersion === -1;
    const gap = !initial && snapshot.version > lastVersion + 1;
    const received = Array.isArray(events) ? events : [];
    const answerFeedback = currentAnswerFeedback(snapshot, received);
    const unanswered = snapshot.pending?.question && !snapshot.pending.requiresAck;
    const answerAllowed = !unanswered && (!snapshot.pending?.requiresAck || answerFeedback);
    const permissions = onlinePermissions(snapshot, online);
    const state = stateText(snapshot, answerFeedback, permissions);
    const stateChanged = state !== lastState;
    const messages = typeof announcement === 'string' && announcement.trim() ? [announcement] : [];
    let cue;
    let correct;
    for (const event of received) {
        if (!event?.eventId || seen.has(event.eventId)) continue;
        seen.add(event.eventId);
        if (initial) continue;
        if (event.kind === 'ANSWERED' && (!answerAllowed
            || event.eventId !== snapshot.lastAnswerEventId
            || !sameAnswer(event.answer, snapshot.lastAnswer))) continue;
        const message = eventText(snapshot, event, permissions);
        if (message) messages.push(message);
        if (event.kind === 'ANSWERED' && typeof event.answer?.correct === 'boolean') {
            correct = event.answer.correct;
            cue = event.kind;
        } else if (Object.hasOwn(CUES, event.kind) && event.kind !== 'ANSWERED') {
            cue = event.kind;
            correct = undefined;
        }
    }
    if (snapshot.lastAnswerEventId && !seen.has(snapshot.lastAnswerEventId)
            && typeof snapshot.lastAnswer?.correct === 'boolean') {
        seen.add(snapshot.lastAnswerEventId);
        if (!initial && answerAllowed) {
            messages.push(answerText(snapshot.lastAnswer));
            cue = 'ANSWERED';
            correct = snapshot.lastAnswer.correct;
        }
    }
    if ((initial || gap || stateChanged) && state) {
        for (let i = messages.length - 1; i >= 0; i--) {
            if (state.includes(messages[i])) messages.splice(i, 1);
        }
        messages.push(state);
    }
    lastVersion = snapshot.version;
    lastState = state;
    lastSnapshot = snapshot;
    confirmedFeedbackId = answerFeedback ? snapshot.lastAnswerEventId : undefined;
    if (messages.length) {
        // One consolidated spoken message per update; avoid accumulating obsolete speech.
        narrate([...new Set(messages)].join(' '));
    }
    if (cue) playSound(cue, correct);
}
