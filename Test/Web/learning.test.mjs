import {test} from 'node:test';
import assert from 'node:assert/strict';
import {renderQuestion, renderAnswerFeedback} from '../../src/Web/static/learning.js';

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
