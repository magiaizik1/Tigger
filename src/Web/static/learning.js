// Views consume server DTOs only. The caller owns authentication and game rules.
const sessions = new WeakMap();
const questions = new WeakMap();
// game.js mounts the tutor synchronously from the confirmed feedback button.
// Its request callback owns the ANSWERED id and checks it before and after HTTP.
const openingFeedback = new WeakMap();

// LAN games can run over HTTP where randomUUID is not exposed.
function conversationId() {
    if (crypto.randomUUID) return crypto.randomUUID();
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    return Array.from(bytes, (n, i) => ([4, 6, 8, 10].includes(i) ? '-' : '')
        + n.toString(16).padStart(2, '0')).join('');
}

function element(parent, tag, text) {
    const node = parent.ownerDocument.createElement(tag);
    if (text !== undefined) node.textContent = text;
    parent.append(node);
    return node;
}
function button(parent, text, action) {
    const node = element(parent, 'button', text);
    node.type = 'button';
    node.addEventListener('click', action);
    return node;
}
function label(id) {
    return String(id).toLowerCase().replaceAll('_', ' ').replace(/\b\w/g, c => c.toUpperCase());
}
function section(root, title) {
    sessions.delete(root);
    questions.delete(root);
    root.replaceChildren();
    const panel = element(root, 'section');
    panel.className = 'learning-card';
    panel.setAttribute('aria-label', title);
    panel.style.overflowWrap = 'anywhere';
    panel.style.minWidth = '0';
    element(panel, 'h3', title);
    return panel;
}

export function mountTopicPicker(root, topics, ranked, onChange) {
    const panel = section(root, 'Rank up to three topics');
    const available = new Map(topics.filter(t => t.available && t.id !== 'UNCLASSIFIED')
        .map(t => [t.id, t.label]));
    const selected = [...new Set(ranked.filter(id => available.has(id)))].slice(0, 3);
    const fields = [1, 2, 3].map(rank => {
        const row = element(panel, 'label', 'Preference ' + rank + ' ');
        row.style.display = 'block';
        const field = element(row, 'select');
        field.style.maxWidth = '100%';
        element(field, 'option', 'No preference').value = '';
        for (const [id, name] of available) element(field, 'option', name).value = id;
        field.addEventListener('change', () => {
            const id = field.value;
            const index = rank - 1;
            const other = selected.indexOf(id);
            if (other >= 0) selected.splice(other, 1);
            if (id && available.has(id)) selected.splice(index, other >= 0 ? 0 : 1, id);
            else selected.splice(index, 1);
            sync();
            onChange([...selected]);
        });
        return field;
    });
    function sync() {
        fields.forEach((input, i) => { input.value = selected[i] ?? ''; });
    }
    button(panel, 'Clear preferences', () => {
        selected.length = 0;
        sync();
        onChange([]);
    });
    sync();
    return () => panel.remove();
}

export function renderQuestion(root, questionDto, onAnswer, accessProfile = {}, {mayAnswer = () => true} = {}) {
    const {id, topic, difficulty, text, options} = questionDto;
    if (!Array.isArray(options) || options.length !== 4) throw new TypeError('Expected four options.');
    const panel = section(root, label(topic) + ' · ' + label(difficulty));
    // The enclosing access surface owns scaling; standalone question views still scale locally.
    panel.style.fontSize = root.closest?.('[data-tigger-access]') ? '100%'
        : Math.max(100, Math.min(200, accessProfile?.textPercent || 100)) + '%';
    element(panel, 'p', text);
    const status = element(panel, 'p');
    status.setAttribute('role', 'status');
    const state = {id, panel, status, options: [...options], busy: false};
    questions.set(root, state);
    const buttons = options.map((option, index) => {
        const choice = button(panel, 'ABCD'[index] + '. ' + option, async () => {
            if (state.busy || questions.get(root) !== state || !root.contains(panel) || !mayAnswer()) return;
            state.busy = true;
            buttons.forEach(b => { b.disabled = true; });
            status.textContent = 'Submitting answer…';
            try {
                const result = await onAnswer(index);
                if (result === false || result?.accepted === false) throw new Error();
                if (questions.get(root) === state) status.textContent = 'Waiting for feedback…';
            } catch {
                if (questions.get(root) !== state || !root.contains(panel)) return;
                // The game may have disconnected, paused, or changed actor
                // while the request was pending. Let its current permissions
                // determine whether the original answer can be retried.
                const allowed = mayAnswer();
                status.textContent = allowed ? 'Answer was not accepted. Please try again.' : '';
                state.busy = false;
                buttons.forEach(b => { b.disabled = !allowed; });
            }
        });
        choice.className = 'answer-choice';
        Object.assign(choice.style, {display:'block', whiteSpace:'normal', maxWidth:'100%', font:'inherit'});
        return choice;
    });
}

export function renderAnswerFeedback(root, answerDto, onAskTutor) {
    const state = questions.get(root);
    const {questionId, selectedIndex, correctIndex, correct, movementDelta} = answerDto;
    const valid = n => Number.isInteger(n) && n >= 0 && n < 4;
    if (!state || state.id !== questionId || !valid(selectedIndex) || !valid(correctIndex)
            || correct !== (selectedIndex === correctIndex)) return;
    // game.js clears the learning area when switching from the question
    // occurrence to its ANSWERED event. Keep the original options and styling.
    if (!root.contains(state.panel)) {
        if (root.children.length) return;
        root.append(state.panel);
    }
    questions.delete(root);
    Array.from(state.panel.querySelectorAll('button')).forEach((b, index) => {
        b.disabled = true;
        if (index === correctIndex) b.setAttribute('data-result', 'correct');
        else if (index === selectedIndex) b.setAttribute('data-result', 'incorrect');
    });
    const {status} = state;
    status.textContent = (correct ? 'Correct! ' : 'Incorrect. ') + 'Correct answer: '
        + 'ABCD'[correctIndex] + '. ' + state.options[correctIndex] + ' • Movement: ' + movementDelta;
    if (onAskTutor) button(state.panel, 'Ask Tutor', () => {
        if (!root.contains(state.panel)) return;
        const doc = root.ownerDocument;
        openingFeedback.set(doc, () => root.contains(state.panel));
        try { onAskTutor(); }
        finally { openingFeedback.delete(doc); }
    });
}

export function renderTutorReply(root, reply) {
    const block = element(root, 'article');
    element(block, 'p', reply.answer);
    if (reply.grounded === false) element(block, 'p', 'This reply is not verified against course sources.');
    for (const source of reply.sources) {
        element(block, 'p', source.fileName + ', p. ' + source.page + ' — ' + source.heading);
    }
    return block;
}

// Standalone callers supply the confirmed id via dataset.eventId or open(id).
// A game-bound callback adds the id itself, without exposing it in the DOM.
export function mountTutor(root, ask, onClose) {
    const panel = section(root, 'Ask Tutor');
    element(panel, 'p', 'If AI is enabled, your question and recent conversation are sent to Groq. Do not include personal information.');
    const log = element(panel, 'div');
    log.setAttribute('role', 'log');
    const status = element(panel, 'p');
    status.setAttribute('role', 'status');
    const form = element(panel, 'form');
    const input = element(element(form, 'label', 'Follow-up question '), 'input');
    input.maxLength = 500;
    input.required = true;
    const send = element(form, 'button', 'Send');
    send.type = 'submit';
    const session = {};
    const active = () => sessions.get(root) === session && root.contains(panel)
        && (!session.feedbackActive || session.feedbackActive());
    function open(eventId) {
        if (!eventId || !root.contains(panel)) throw new Error('An answered event is required.');
        begin(eventId);
    }
    function begin(eventId, feedbackActive) {
        sessions.set(root, session);
        Object.assign(session, {eventId, feedbackActive, conversationId: conversationId(), busy: false});
        log.replaceChildren();
        status.textContent = '';
        input.value = '';
        input.disabled = send.disabled = false;
        input.focus();
    }
    async function submit(message) {
        if (!active() || session.busy || !message || message.length > 500) return;
        const {conversationId, eventId} = session;
        const current = () => active() && session.conversationId === conversationId;
        session.busy = input.disabled = send.disabled = true;
        status.textContent = 'Waiting for tutor reply…';
        try {
            const request = {conversationId, message};
            if (eventId) request.eventId = eventId;
            const reply = await ask(request);
            if (!current()) return;
            if (reply.conversationId !== conversationId) throw new Error();
            element(log, 'p', 'You: ' + message);
            const block = renderTutorReply(log, reply);
            for (const prompt of reply.followUps) button(block, prompt, () => submit(prompt));
            input.value = '';
            status.textContent = '';
        } catch {
            if (current()) {
                input.value = message;
                status.textContent = 'Tutor unavailable. Press Send to retry.';
            }
        } finally {
            if (current()) {
                session.busy = input.disabled = send.disabled = false;
                input.focus();
            }
        }
    }
    form.addEventListener('submit', event => {
        event.preventDefault();
        submit(input.value.trim());
    });
    function close() {
        if (!root.contains(panel)) return;
        sessions.delete(root);
        panel.remove();
        onClose?.();
    }
    button(panel, 'Close', close);
    input.disabled = send.disabled = true;
    const feedbackActive = openingFeedback.get(root.ownerDocument);
    if (root.dataset.eventId) open(root.dataset.eventId);
    else if (feedbackActive?.()) begin(undefined, feedbackActive);
    return {open, close};
}

export function renderLearningReport(root, report, onPractice) {
    const panel = section(root, 'Learning report');
    if (!report.attempts) {
        element(panel, 'p', 'No answers recorded yet.');
        return;
    }
    element(panel, 'p', report.correct + '/' + report.attempts + ' correct ('
        + Math.round(100 * report.correct / report.attempts) + '%)');
    for (const row of report.topics) {
        const title = label(row.topic) + ': ' + row.correct + '/' + row.attempts;
        const bar = element(element(panel, 'p', title + ' '), 'progress');
        bar.setAttribute('aria-label', title);
        bar.max = row.attempts || 1;
        bar.value = row.correct;
        bar.style.maxWidth = '100%';
    }
    const topics = [...report.recommendedTopics];
    if (topics.length) {
        element(panel, 'p', 'Recommended: ' + topics.map(label).join(', '));
        if (onPractice) button(panel, 'Practice recommended topics', () => onPractice([...topics]));
    }
}
