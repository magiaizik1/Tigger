import {test} from 'node:test';
import assert from 'node:assert/strict';
import {renderQuestion, renderAnswerFeedback, mountTutor} from '../../src/Web/static/learning.js';

// Minimal DOM for the question-to-feedback transition used by game.js.
class Element {
    constructor(tag) { this.tag = tag; }
    ownerDocument = doc;
    children = [];
    style = {};
    dataset = {};
    listeners = {};
    textContent = '';
    append(node) { this.children.push(node); }
    replaceChildren() { this.children = []; }
    contains(node) { return node === this || this.children.some(c => c.contains(node)); }
    setAttribute(name, value) { this[name] = value; }
    addEventListener(type, fn) { this.listeners[type] = fn; }
    click() { if (!this.disabled) this.listeners.click(); }
    focus() { doc.activeElement = this; }
    querySelectorAll(tag) {
        return this.children.flatMap(c => [...(c.tag === tag ? [c] : []), ...c.querySelectorAll(tag)]);
    }
}
const doc = {createElement: tag => new Element(tag)};
const question = {id:7, topic:'REVIEWS', difficulty:'HARD', text:'Choose', options:['One','Two','Three','Four']};
const answer = {questionId:7, selectedIndex:0, correctIndex:1, correct:false, movementDelta:-3};

test('feedback survives game.js clearing the question area and disables old choices', () => {
    const root = new Element('div');
    let opened = 0;
    renderQuestion(root, question, () => assert.fail('Stale choice'));
    root.replaceChildren();
    renderAnswerFeedback(root, answer, () => opened++);
    const status = root.querySelectorAll('p').find(p => p.role === 'status');
    assert.match(status.textContent, /Incorrect.*B\. Two.*-3/);
    const buttons = root.querySelectorAll('button');
    assert.equal(buttons.length, 5);
    assert.ok(buttons.slice(0, 4).every(b => b.disabled));
    buttons[4].click();
    root.replaceChildren();
    buttons[4].click();
    assert.equal(opened, 1);
});

test('feedback cannot replace newer content or a different question', () => {
    const root = new Element('div');
    renderQuestion(root, question, () => {});
    root.replaceChildren();
    renderAnswerFeedback(root, {...answer, questionId:8}, () => {});
    assert.equal(root.children.length, 0);
    const replacement = new Element('section');
    root.append(replacement);
    renderAnswerFeedback(root, answer, () => {});
    assert.deepEqual(root.children, [replacement]);
});

test('game adapter binds the confirmed event to tutor submissions and follow-ups', async () => {
    const root = new Element('div'), panel = new Element('section'), requests = [];
    const eventId = crypto.randomUUID();
    renderQuestion(root, question, () => {});
    root.replaceChildren();
    renderAnswerFeedback(root, answer, () => {
        // Same callback contract as showTutor(eventId) in game.js.
        mountTutor(panel, async request => {
            requests.push({...request, eventId});
            return {conversationId:request.conversationId, answer:'Explanation', sources:[], followUps:['More?']};
        });
    });
    root.querySelectorAll('button').at(-1).click();
    const [input] = panel.querySelectorAll('input');
    assert.equal(input.disabled, false);
    input.value = 'Why?';
    const submit = () => panel.querySelectorAll('form')[0].listeners.submit({preventDefault() {}});
    submit();
    await Promise.resolve();
    panel.querySelectorAll('button').find(b => b.textContent === 'More?').click();
    await Promise.resolve();
    assert.deepEqual(requests.map(r => r.message), ['Why?', 'More?']);
    assert.ok(requests.every(r => r.eventId === eventId && r.conversationId === requests[0].conversationId));
    root.replaceChildren();
    input.value = 'Stale';
    submit();
    assert.equal(requests.length, 2);
});

test('standalone tutor requires an event and ignores replies after switching events', async () => {
    const root = new Element('section');
    let finish;
    const tutor = mountTutor(root, request => new Promise(resolve => {
        assert.equal(request.eventId, 'first');
        finish = () => resolve({conversationId:request.conversationId, answer:'Old', sources:[], followUps:[]});
    }));
    const [input] = root.querySelectorAll('input');
    assert.equal(input.disabled, true);
    assert.throws(() => tutor.open(null));
    tutor.open('first');
    input.value = 'Why?';
    root.querySelectorAll('form')[0].listeners.submit({preventDefault() {}});
    tutor.open('second');
    finish();
    await Promise.resolve();
    assert.equal(root.querySelectorAll('article').length, 0);
    assert.equal(input.disabled, false);
});

test('a mismatched tutor reply stays private and retry restores cited follow-ups', async () => {
    const root = new Element('section');
    const requests = [];
    const tutor = mountTutor(root, async request => {
        requests.push(request);
        if (requests.length === 1) {
            return {conversationId:'other', answer:'Private', sources:[], followUps:['Wrong prompt']};
        }
        return {conversationId:request.conversationId, answer:'Use the Product Backlog.',
            sources:[{fileName:'Lecture09.pdf', page:47, heading:'Change Management and Agile Methods'}],
            followUps:['Example?']};
    });
    tutor.open('confirmed');
    const [input] = root.querySelectorAll('input');
    const submit = () => root.querySelectorAll('form')[0].listeners.submit({preventDefault() {}});
    input.value = 'Where do changes go?';
    submit();
    submit();
    await Promise.resolve();
    assert.equal(requests.length, 1);
    assert.equal(root.querySelectorAll('article').length, 0);
    assert.match(root.querySelectorAll('p').find(p => p.role === 'status').textContent, /retry/);
    assert.equal(input.value, 'Where do changes go?');
    assert.equal(input.disabled, false);
    submit();
    await Promise.resolve();
    assert.deepEqual(requests[1], requests[0]);
    const [reply] = root.querySelectorAll('article');
    assert.deepEqual(reply.querySelectorAll('p').map(p => p.textContent),
        ['Use the Product Backlog.', 'Lecture09.pdf, p. 47 — Change Management and Agile Methods']);
    reply.querySelectorAll('button')[0].click();
    await Promise.resolve();
    assert.deepEqual(requests[2], {...requests[0], eventId:'confirmed', message:'Example?'});
});

test('confirmed answer gets distinct presentation markers without unlocking old choices', () => {
    const root = new Element('div');
    renderQuestion(root, question, () => assert.fail('Feedback must not submit again'));
    assert.equal(root.children[0].className, 'learning-card');
    renderAnswerFeedback(root, answer, () => {});
    const choices = root.querySelectorAll('button').slice(0,4);
    assert.deepEqual(choices.map(b => b['data-result']), ['incorrect','correct',undefined,undefined]);
    assert.ok(choices.every(b => b.disabled && b.className === 'answer-choice'));
    choices.forEach(b => b.click());
    assert.match(root.querySelectorAll('p').find(p => p.role === 'status').textContent, /Correct answer: B/);
});

test('question text scaling is applied once inside a profile-controlled screen', () => {
    const root = new Element('div');
    root.closest = () => root;
    renderQuestion(root, question, () => {}, {textPercent:200});
    assert.equal(root.children[0].style.fontSize, '100%');
    const standalone = new Element('div');
    renderQuestion(standalone, question, () => {}, {textPercent:200});
    assert.equal(standalone.children[0].style.fontSize, '200%');
});

test('AI replies disclose unverified content without presenting a course citation', async () => {
    const root = new Element('section');
    const tutor = mountTutor(root, async request => ({
        conversationId: request.conversationId, answer: 'AI-generated explanation (Groq):\nWhite-box testing examines code.',
        grounded: false, sources: [], followUps: []
    }));
    tutor.open('confirmed');
    assert.ok(root.querySelectorAll('p').some(p => p.textContent.includes('sent to Groq')));
    root.querySelectorAll('input')[0].value = 'What is white-box testing?';
    root.querySelectorAll('form')[0].listeners.submit({preventDefault() {}});
    await Promise.resolve();
    assert.deepEqual(root.querySelectorAll('article')[0].querySelectorAll('p').map(p => p.textContent),
        ['AI-generated explanation (Groq):\nWhite-box testing examines code.',
            'This reply is not verified against course sources.']);
});
