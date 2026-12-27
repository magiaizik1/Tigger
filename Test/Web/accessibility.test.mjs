// Run from the repository with Node 22+: node --test Test/Web/accessibility.test.mjs
// A small DOM and audio boundary fixture keeps these tests offline and dependency-free.
// Real browser layout, installed voices and audible playback are separate acceptance tests.
import {test, beforeEach, afterEach} from 'node:test';
import assert from 'node:assert/strict';
import * as access from '../../src/Web/static/accessibility.js';

class Element {
    constructor(document, tag, text = '') {
        this.ownerDocument = document;
        this.tagName = tag.toUpperCase();
        this.children = [];
        this.dataset = {};
        this.attributes = {};
        this.listeners = new Map();
        this.style = new Map();
        this.style.setProperty = (key, value) => this.style.set(key, value);
        this.style.getPropertyValue = key => this.style.get(key) ?? '';
        this.text = text;
        this.value = '';
        this.checked = false;
        this.hidden = false;
    }
    append(...children) {
        for (const node of children) {
            node.parentNode = this;
            this.children.push(node);
        }
    }
    prepend(node) {
        node.parentNode = this;
        this.children.unshift(node);
    }
    replaceChildren(...children) {
        for (const node of this.children) node.parentNode = undefined;
        this.children = [];
        this.text = '';
        this.append(...children);
    }
    remove() {
        if (this.parentNode) this.parentNode.children = this.parentNode.children.filter(node => node !== this);
        this.parentNode = undefined;
    }
    get isConnected() {
        return this === this.ownerDocument.body || this === this.ownerDocument.head
            || !!this.parentNode?.isConnected;
    }
    setAttribute(key, value) { this.attributes[key] = String(value); }
    getAttribute(key) { return this.attributes[key]; }
    addEventListener(type, callback) {
        if (!this.listeners.has(type)) this.listeners.set(type, new Set());
        this.listeners.get(type).add(callback);
    }
    removeEventListener(type, callback) { this.listeners.get(type)?.delete(callback); }
    emit(type, options = {}) {
        const event = {target: this, isTrusted: false, preventDefault() { this.defaultPrevented = true; }, ...options};
        for (const callback of this.listeners.get(type) || []) callback(event);
        return event;
    }
    set textContent(text) {
        this.replaceChildren();
        this.text = String(text);
        this.textWrites = (this.textWrites || 0) + 1;
    }
    get textContent() { return this.text + this.children.map(child => child.textContent).join(''); }
    querySelector(selector) {
        const key = selector.match(/^\[data-([a-z-]+)\]$/)?.[1]
            ?.replace(/-([a-z])/g, (_, c) => c.toUpperCase());
        return descendants(this).find(node => key && Object.hasOwn(node.dataset, key)) || null;
    }
}
function descendants(root) {
    return root.children.flatMap(child => [child, ...descendants(child)]);
}
function makeDocument() {
    const doc = {
        createElement(tag) { return new Element(this, tag); },
        createTextNode(text) { return new Element(this, '#text', text); },
        getElementById(id) { return [...descendants(this.head), ...descendants(this.body)].find(node => node.id === id); }
    };
    doc.head = doc.createElement('head');
    doc.body = doc.createElement('body');
    return doc;
}
function control(root, name) {
    const result = descendants(root).find(node => node.name === name);
    assert.ok(result, name);
    return result;
}
function button(root, text) {
    const result = descendants(root).find(node => node.tagName === 'BUTTON' && node.textContent === text);
    assert.ok(result, text);
    return result;
}

let doc, root, storage, voices, speech, audio;
function installGlobal(name, value) {
    Object.defineProperty(globalThis, name, {configurable: true, writable: true, value});
}
beforeEach(() => {
    doc = makeDocument();
    root = doc.createElement('main');
    doc.body.append(root);
    storage = new Map();
    installGlobal('localStorage', {
        getItem: key => storage.get(key) ?? null,
        setItem: (key, value) => storage.set(key, value)
    });
    voices = [{name: 'English', lang: 'en-US'}];
    speech = {
        spoken: [], canceled: 0, pending: false, speaking: false,
        getVoices: () => voices,
        speak(utterance) { this.spoken.push(utterance); this.pending = true; },
        cancel() { this.canceled++; this.pending = this.speaking = false; },
        addEventListener() {}, removeEventListener() {}
    };
    installGlobal('speechSynthesis', speech);
    installGlobal('SpeechSynthesisUtterance', class { constructor(text) { this.text = text; } });
    audio = {contexts: 0, oscillators: [], closed: 0};
    installGlobal('AudioContext', class {
        constructor() { audio.contexts++; this.state = 'suspended'; this.currentTime = 1; this.destination = {}; }
        resume() { this.state = 'running'; return Promise.resolve(); }
        close() { audio.closed++; this.state = 'closed'; return Promise.resolve(); }
        createOscillator() {
            const oscillator = {
                frequency: {}, starts: 0, stops: 0, connect() {}, disconnect() {},
                start() { this.starts++; }, stop() { this.stops++; }
            };
            audio.oscillators.push(oscillator);
            return oscillator;
        }
        createGain() {
            return {gain: {setValueAtTime() {}, linearRampToValueAtTime() {}}, connect() {}, disconnect() {}};
        }
    });
});
afterEach(() => access.stopAccessibleFeedback());
function defaults() { return access.loadAccessProfile(); }
function apply(overrides = {}) {
    const profile = {...defaults(), ...overrides};
    access.applyAccessProfile(root, profile);
    return profile;
}
const snapshot = (overrides = {}) => ({
    gameId: 'game-one', version: 1,
    players: [{name: 'Magi', color: 'RED'}, {name: 'Roni', color: 'BLUE'}],
    phase: 'WAITING_FOR_ROLL', activePlayer: 'RED',
    allowedCommands: ['ROLL'], ranking: [], legalMoves: [], elapsedMillis: 0,
    ...overrides
});
const liveText = () => root.querySelector('[data-access-live]').textContent;
const statusText = () => root.querySelector('[data-access-availability]').textContent;

test('defaults match Java and all allowed profile combinations round trip', () => {
    const base = defaults();
    assert.deepEqual(base, {
        textPercent: 100, boardPercent: 100, colorMode: 'STANDARD',
        highContrast: false, narration: false, sound: false, reducedMotion: false,
        keyboardHints: false, timingMode: 'STANDARD'
    });
    for (const textPercent of [100, 125, 150, 175, 200]) {
        for (const boardPercent of [100, 125, 150, 200]) {
            for (const colorMode of ['STANDARD', 'PROTAN', 'DEUTAN', 'TRITAN', 'MONOCHROME']) {
                const profile = {...base, textPercent, boardPercent, colorMode,
                    highContrast: true, narration: true, sound: true, reducedMotion: true,
                    keyboardHints: true, timingMode: 'FLEXIBLE'};
                assert.equal(access.saveAccessProfile({...profile, personalData: 'not stored'}), true);
                assert.deepEqual(access.loadAccessProfile(), profile);
                const stored = JSON.parse(storage.get('tigger.accessibility'));
                assert.equal(stored.version, '1');
                assert.ok(!('personalData' in stored));
            }
        }
    }
});

test('invalid and incomplete stored preferences fall back without rewriting', () => {
    const base = defaults();
    for (const value of ['{bad json', JSON.stringify({...base, version: '2'}),
        JSON.stringify({...base, version: '1', boardPercent: 175}),
        JSON.stringify({...base, version: '1', sound: 'true'}),
        JSON.stringify({version: '1', textPercent: 150})]) {
        storage.set('tigger.accessibility', value);
        assert.deepEqual(defaults(), base);
        assert.equal(storage.get('tigger.accessibility'), value);
    }
    assert.throws(() => access.saveAccessProfile({...base, colorMode: 'invalid'}), TypeError);
});

test('blocked storage is reported without failing the app', () => {
    const base = defaults();
    installGlobal('localStorage', {
        getItem() { throw new Error('Blocked'); },
        setItem() { throw new Error('Quota'); }
    });
    assert.deepEqual(defaults(), base);
    access.applyAccessProfile(root, base);
    assert.match(statusText(), /Unable to load/);
    assert.equal(access.saveAccessProfile(base), false);
    assert.match(statusText(), /Unable to save/);
});

test('apply sets all visual hooks, resets scale and does not accumulate', () => {
    const profile = apply({textPercent: 200, boardPercent: 200, colorMode: 'MONOCHROME',
        highContrast: true, reducedMotion: true, keyboardHints: true, timingMode: 'FLEXIBLE'});
    assert.equal(root.style.getPropertyValue('--tigger-text-size'), '200%');
    assert.equal(root.style.getPropertyValue('--tigger-board-zoom'), '2');
    assert.equal(root.dataset.highContrast, 'true');
    assert.equal(root.dataset.reducedMotion, 'true');
    assert.equal(root.dataset.timingMode, 'FLEXIBLE');
    assert.equal(root.querySelector('[data-access-key-hints]').hidden, false);
    access.applyAccessProfile(root, profile);
    assert.equal(root.style.getPropertyValue('--tigger-text-size'), '200%');
    assert.equal(doc.head.children.length, 1);
    assert.equal(root.querySelector('[data-access-live]').getAttribute('aria-live'), 'polite');
    const palettes = [];
    for (const mode of ['STANDARD', 'PROTAN', 'DEUTAN', 'TRITAN', 'MONOCHROME']) {
        access.applyAccessProfile(root, {...profile, colorMode: mode});
        const colors = ['red', 'blue', 'green', 'yellow'].map(color =>
            root.style.getPropertyValue('--tigger-player-' + color));
        assert.equal(new Set(colors).size, 4);
        palettes.push(colors.join());
    }
    assert.equal(new Set(palettes).size, 5);
    access.applyAccessProfile(root, defaults());
    assert.equal(root.style.getPropertyValue('--tigger-text-size'), '100%');
    assert.equal(root.style.getPropertyValue('--tigger-board-zoom'), '1');
    assert.equal(root.querySelector('[data-access-key-hints]').hidden, true);
});

test('settings preview edits draft only, cancel restores profile, apply sends one complete profile', () => {
    const profile = apply();
    const host = doc.createElement('div');
    root.append(host);
    const applied = [];
    const dispose = access.mountAccessibility(host, profile, value => applied.push(value));
    const form = host.children[0];
    const preview = form.children.find(child => child.className === 'access-preview');
    control(form, 'textPercent').value = '200';
    control(form, 'boardPercent').value = '150';
    control(form, 'colorMode').value = 'TRITAN';
    for (const key of ['highContrast','narration','sound','reducedMotion','keyboardHints','timingMode']) {
        control(form, key).checked = true;
    }
    form.emit('change');
    assert.equal(preview.style.getPropertyValue('--tigger-text-size'), '32px');
    assert.equal(preview.style.getPropertyValue('--tigger-board-zoom'), '1.5');
    assert.equal(root.style.getPropertyValue('--tigger-text-size'), '100%');
    assert.equal(preview.dataset.colorMode, 'TRITAN');
    assert.equal(descendants(preview).filter(node => Object.hasOwn(node.dataset, 'accessToken')).length, 4);
    assert.deepEqual(applied, []);
    assert.equal(storage.size, 0);
    button(form, 'Cancel').emit('click');
    assert.equal(control(form, 'textPercent').value, '100');
    assert.equal(control(form, 'sound').checked, false);
    control(form, 'textPercent').value = '175';
    control(form, 'timingMode').checked = true;
    form.emit('submit');
    assert.deepEqual(applied, [{...profile, textPercent: 175, timingMode: 'FLEXIBLE'}]);
    control(form, 'textPercent').value = '200';
    form.emit('keydown', {key: 'Escape'});
    assert.equal(control(form, 'textPercent').value, '175');
    assert.equal(applied.length, 1);
    dispose();
    assert.equal(host.children.length, 0);
});

test('unavailable voice still gives accessible plain text, no HTML interpretation', () => {
    apply({narration: true});
    voices = [{lang: 'he-IL'}];
    const content = '<img src=x onerror=alert(1)> & Hello';
    access.narrate(content);
    assert.equal(liveText(), content);
    assert.equal(speech.spoken.length, 0);
    assert.match(statusText(), /unavailable/);
    assert.equal(root.querySelector('[data-access-live]').children.length, 0);
    voices = [{lang: 'en-GB'}];
    access.narrate('New turn');
    assert.equal(speech.spoken.at(-1).lang, 'en-GB');
    speech.spoken.at(-1).onerror({error: 'audio-hardware'});
    assert.match(statusText(), /could not play/);
});

test('sound needs a user gesture and obeys mute, shutdown and speech priority', async () => {
    apply({sound: true});
    access.playSound('CAPTURE');
    root.emit('pointerdown');
    assert.equal(audio.contexts, 0);
    root.emit('pointerdown', {isTrusted: true});
    await Promise.resolve();
    assert.equal(audio.contexts, 1);
    access.playSound('ANSWERED', false);
    assert.deepEqual(audio.oscillators.map(tone => tone.frequency.value), [440, 260]);
    access.applyAccessProfile(root, {...defaults(), sound: true, narration: true});
    access.narrate('Answer incorrect.');
    assert.ok(audio.oscillators.every(tone => tone.stops >= 2));
    access.playSound('GAME_FINISHED');
    assert.equal(audio.oscillators.length, 2);
    access.applyAccessProfile(root, defaults());
    access.playSound('CAPTURE');
    assert.equal(audio.oscillators.length, 2);
    access.stopAccessibleFeedback();
    assert.equal(audio.closed, 1);
});

test('snapshots announce current player and question options without old answers or timer flood', () => {
    apply({narration: true});
    const old = {eventId: 'old', kind: 'ANSWERED', answer: {correct: true}};
    access.onAccessibleSnapshot(snapshot(), [old]);
    assert.match(liveText(), /Magi \(RED\).*Roll the dice/);
    assert.doesNotMatch(liveText(), /Answer correct/);
    const count = speech.spoken.length;
    access.onAccessibleSnapshot(snapshot({version: 2, elapsedMillis: 1000}), [old]);
    assert.equal(speech.spoken.length, count);
    const question = {id: 2, text: 'Which design?', options: ['First', 'Second', 'Third', 'Fourth']};
    const asked = {eventId: 'q1', kind: 'QUESTION_SHOWN', questionId: 2};
    const state = snapshot({version: 3, phase: 'WAITING_FOR_EVENT',
        allowedCommands: ['ANSWER'], pending: {question, eventId: 'pending'}});
    access.onAccessibleSnapshot(state, [old, asked]);
    assert.match(liveText(), /Option 1: First.*Option 4: Fourth/);
    assert.doesNotMatch(liveText(), /Answer correct|Answer incorrect/);
    const afterQuestion = speech.spoken.length;
    access.onAccessibleSnapshot(state, [old, asked]);
    assert.equal(speech.spoken.length, afterQuestion);
    access.onAccessibleSnapshot(snapshot({version: 1}), [{eventId: 'stale', kind: 'CAPTURE', message: 'Stale'}]);
    assert.equal(speech.spoken.length, afterQuestion);
});

test('gap recovery and confirmed answers are deduplicated; finished ranking and cleanup work', () => {
    apply({narration: true});
    access.onAccessibleSnapshot(snapshot());
    const answer = {questionId: 2, selectedIndex: 0, correctIndex: 1, correct: false};
    const gap = snapshot({version: 8, activePlayer: 'BLUE', lastAnswerEventId: 'answer-2',
        lastAnswer: answer, phase: 'WAITING_FOR_SELECTION', allowedCommands: ['SELECT_TOKEN'],
        legalMoves: [{tokenId: 1}, {tokenId: 3}]});
    access.onAccessibleSnapshot(gap, []);
    assert.match(liveText(), /Answer incorrect.*Roni \(BLUE\).*Available tokens: 1, 3/);
    const count = speech.spoken.length;
    access.onAccessibleSnapshot(gap, [{eventId: 'answer-2', kind: 'ANSWERED', answer}]);
    assert.equal(speech.spoken.length, count);
    const finished = snapshot({version: 9, phase: 'GAME_FINISHED', ranking: ['BLUE', 'RED']});
    access.onAccessibleSnapshot(finished, [{eventId: 'win', kind: 'GAME_FINISHED'}]);
    assert.match(liveText(), /Game finished.*Place 1: Roni \(BLUE\).*Place 2: Magi/);
    access.stopAccessibleFeedback();
    const lastCount = speech.spoken.length;
    access.onAccessibleSnapshot(gap);
    access.narrate('Old screen');
    assert.equal(speech.spoken.length, lastCount);
    access.applyAccessProfile(root, {...defaults(), narration: true});
    access.onAccessibleSnapshot(snapshot({gameId: 'new-game', version: 0}));
    assert.match(liveText(), /Magi \(RED\)/);
});

test('missing browser speech and audio APIs degrade to text', () => {
    installGlobal('speechSynthesis', undefined);
    installGlobal('SpeechSynthesisUtterance', undefined);
    installGlobal('AudioContext', undefined);
    apply({narration: true, sound: true});
    access.narrate('Ready to play');
    root.emit('pointerdown', {isTrusted: true});
    access.playSound('TURN_CHANGED');
    assert.equal(liveText(), 'Ready to play');
    assert.match(statusText(), /English narration is unavailable/);
    assert.match(statusText(), /Sound is unavailable/);
});

test('late snapshots from a prior game cannot overwrite the ongoing game', () => {
    apply({narration: true});
    access.onAccessibleSnapshot(snapshot());
    access.onAccessibleSnapshot(snapshot({gameId: 'game-two', version: 1, activePlayer: 'BLUE'}));
    const count = speech.spoken.length;
    access.onAccessibleSnapshot(snapshot({gameId: 'game-one', version: 5, paused: true}));
    assert.equal(speech.spoken.length, count);
    assert.match(liveText(), /Roni \(BLUE\)/);
});

test('active game binding rejects delayed snapshots even before the new game first arrives', () => {
    access.applyAccessProfile(root, {...defaults(), narration: true}, 'game-one');
    access.onAccessibleSnapshot(snapshot());
    access.stopAccessibleFeedback();
    const nextRoot = doc.createElement('main');
    doc.body.append(nextRoot);
    access.applyAccessProfile(nextRoot, {...defaults(), narration: true}, 'game-two');
    const count = speech.spoken.length;
    access.onAccessibleSnapshot(snapshot({version: 99}));
    assert.equal(speech.spoken.length, count);
    access.onAccessibleSnapshot(snapshot({gameId: 'game-two', version: 1, activePlayer: 'BLUE'}));
    assert.match(nextRoot.querySelector('[data-access-live]').textContent, /Roni/);
    access.onAccessibleSnapshot(snapshot({version: 100}));
    access.onAccessibleSnapshot(snapshot({gameId: 'game-two', version: 2, paused: true}));
    assert.equal(nextRoot.querySelector('[data-access-live]').textContent, 'Game paused.');
});

test('new event identities announce identical text while a retry does not mutate live region', () => {
    apply();
    access.onAccessibleSnapshot(snapshot());
    const live = root.querySelector('[data-access-live]');
    const one = {kind: 'NOTICE', eventId: 'one', message: 'Try again.'};
    const two = {...one, eventId: 'two'};
    access.onAccessibleSnapshot(snapshot({version: 2}), [one]);
    assert.equal(liveText(), one.message);
    const writes = live.textWrites;
    access.onAccessibleSnapshot(snapshot({version: 3}), [one, two]);
    assert.equal(liveText(), two.message);
    assert.ok(live.textWrites > writes);
    const after = live.textWrites;
    access.onAccessibleSnapshot(snapshot({version: 3}), [one, two]);
    assert.equal(live.textWrites, after);
});

test('old audio context rejection cannot overwrite a new running context', async () => {
    let rejectOld;
    let count = 0;
    installGlobal('AudioContext', class {
        constructor() { this.number = ++count; this.state = 'suspended'; }
        resume() {
            if (this.number === 1) return new Promise((_resolve, reject) => { rejectOld = reject; });
            this.state = 'running'; return Promise.resolve();
        }
        close() { this.state = 'closed'; return Promise.resolve(); }
    });
    apply({sound: true});
    root.emit('pointerdown', {isTrusted: true});
    access.stopAccessibleFeedback();
    apply({sound: true});
    root.emit('pointerdown', {isTrusted: true});
    await Promise.resolve();
    rejectOld(new Error('Old audio failure'));
    await Promise.resolve(); await Promise.resolve();
    assert.doesNotMatch(statusText(), /could not start/);
    assert.equal(count, 2);
});

test('signed-in profiles store independent preferences without changing device defaults', () => {
    const device = {...defaults(), textPercent: 125};
    const a = {...defaults(), textPercent: 200, sound: true};
    const b = {...defaults(), boardPercent: 150};
    assert.equal(access.saveAccessProfile(device), true);
    assert.equal(access.saveAccessProfile(a, 'profile-a'), true);
    assert.equal(access.saveAccessProfile(b, 'profile-b'), true);
    assert.deepEqual(access.loadAccessProfile('profile-a'), a);
    assert.deepEqual(access.loadAccessProfile('profile-b'), b);
    assert.deepEqual(access.loadAccessProfile(), device);
    assert.equal(access.loadAccessProfile('profile-c').textPercent, 100);
});

test('unrelated acknowledgements and repeated questions never disclose historical feedback', () => {
    apply({narration: true});
    const question = {id: 2, text: 'Which design?', options: ['One', 'Two', 'Three', 'Four']};
    const answer = {questionId: 2, selectedIndex: 0, correctIndex: 1, correct: false, movementDelta: -1};
    const event = {eventId: 'old-answer', actor: 'RED', kind: 'ANSWERED', answer};
    access.onAccessibleSnapshot(snapshot());
    access.onAccessibleSnapshot(snapshot({version: 2, lastAnswer: answer, lastAnswerEventId: 'old-answer',
        pending: {eventId: 'surprise', type: 'SURPRISE', actor: 'RED', requiresAck: true}}), [event]);
    assert.doesNotMatch(liveText(), /Answer incorrect/);
    const pending = {eventId: 'question-new', type: 'QUESTION', actor: 'RED', question, requiresAck: false};
    access.onAccessibleSnapshot(snapshot({version: 3, pending, lastAnswer: answer,
        lastAnswerEventId: 'old-answer', allowedCommands: ['ANSWER']}), [event]);
    assert.doesNotMatch(liveText(), /Answer incorrect/);
    access.onAccessibleSnapshot(snapshot({version: 4, pending: {...pending, requiresAck: true},
        lastAnswer: answer, lastAnswerEventId: 'new-answer', allowedCommands: ['ACK']}), []);
    assert.match(liveText(), /Answer incorrect/);
    access.stopAccessibleFeedback();
    assert.equal(liveText(), '');
});

test('manual narration replaces earlier speech and tolerates a failing voice API', () => {
    apply({narration: true});
    access.narrate('First screen');
    const old = speech.spoken.at(-1);
    const cancellations = speech.canceled;
    access.narrate('Second screen');
    assert.ok(speech.canceled > cancellations);
    old.onerror({error: 'voice-unavailable'});
    assert.doesNotMatch(statusText(), /could not play/);
    speech.getVoices = () => { throw new Error('Browser voice failure'); };
    assert.doesNotThrow(() => access.narrate('Text fallback'));
    assert.equal(liveText(), 'Text fallback');
    assert.match(statusText(), /unavailable/);
});

test('failed cancellation prevents additional utterances until confirmed recovery', () => {
    apply({narration: true});
    access.narrate('First screen');
    const old = speech.spoken.at(-1);
    const cancel = speech.cancel;
    speech.cancel = () => { throw new Error('Cannot stop browser speech'); };
    try {
        access.narrate('New screen');
        assert.equal(speech.spoken.length, 1, 'Do not queue new speech when cancellation fails');
        assert.match(statusText(), /could not be stopped/);
        assert.equal(liveText(), 'New screen');
        old.onstart();
        assert.match(statusText(), /could not be stopped/, 'Obsolete callbacks cannot clear the failure');
        access.applyAccessProfile(root, {...defaults(), narration: false});
        assert.match(statusText(), /could not be stopped/);
        access.applyAccessProfile(root, {...defaults(), narration: true});
        access.narrate('Still unsafe');
        assert.equal(speech.spoken.length, 1);
        speech.cancel = cancel;
        access.narrate('Recovered');
        assert.equal(speech.spoken.length, 2);
        assert.doesNotMatch(statusText(), /could not be stopped/);
    } finally { speech.cancel = cancel; }
});

test('reduced-motion podium announces all seats once, including duplicate names and fourth place',()=>{
    apply({narration:true,reducedMotion:true,highContrast:true,textPercent:200});
    const ranking=['GREEN','RED','YELLOW','BLUE'];
    const finished=snapshot({phase:'GAME_FINISHED',activePlayer:null,allowedCommands:[],ranking,
        players:ranking.map(color=>({color,name:'Alex'}))});
    access.onAccessibleSnapshot(finished,[]);
    assert.match(liveText(),/Place 1: Alex \(GREEN\).*Place 2: Alex \(RED\).*Place 3: Alex \(YELLOW\).*Place 4: Alex \(BLUE\)/);
    const count=speech.spoken.length;
    access.onAccessibleSnapshot(finished,[]);
    assert.equal(speech.spoken.length,count);
    access.stopAccessibleFeedback();
});

test('online announcements scope instructions and token choices to the connected authorized human seat', () => {
    apply({narration: true});
    const players = [{name:'Magi',color:'RED',kind:'HUMAN',profileId:'p1'},
        {name:'Roni',color:'BLUE',kind:'HUMAN',profileId:'p2'}];
    const state = snapshot({players,allowedCommands:['SELECT_TOKEN'],legalMoves:[{tokenId:1}],
        notice:'Choose an available token.'});
    const seat = (seatColor,profileId,connected=true,canCommand=()=>true) =>
        ({online:{seatColor,profileId,connected,canCommand}});
    const check = (yes,no) => {
        assert.match(liveText(),yes);
        assert.doesNotMatch(liveText(),no);
        assert.equal(speech.spoken.at(-1).text,liveText());
    };
    access.onAccessibleSnapshot(state,[],seat('BLUE','p2'));
    check(/Waiting for Magi/,/Choose|Available tokens/);
    access.onAccessibleSnapshot(state,[],seat('RED','p1'));
    check(/Choose an available token.*Available tokens: 1/,/Waiting for/);
    access.onAccessibleSnapshot({...state,version:2,activePlayer:'BLUE'},[
        {eventId:'notice',kind:'NOTICE',message:'Choose an opponent.'},
        {eventId:'capture',kind:'CAPTURE',actor:'BLUE',tokenId:4,message:'Choose again.'}
    ],seat('RED','p1'));
    check(/Token 4 captured.*Waiting for Roni/,/Choose|Available tokens/);
    access.onAccessibleSnapshot({...state,version:3},[],seat('RED','p1',false));
    check(/Connection unavailable/,/Choose|Available tokens/);
    access.onAccessibleSnapshot({...state,version:4,paused:true},[],seat('RED','p1'));
    check(/Game paused/,/Choose|Available tokens/);
    access.onAccessibleSnapshot({...state,version:5},[],seat('RED','wrong-profile'));
    check(/Waiting for Magi/,/Choose|Available tokens/);
    access.onAccessibleSnapshot({...state,version:6,players:[{...players[0],kind:'BOT'},players[1]]},[],seat('RED','p1'));
    check(/Waiting for Magi/,/Choose|Available tokens/);
    access.onAccessibleSnapshot({...state,version:7},[],seat('RED','p1',true,()=>false));
    check(/Waiting for the current action/,/Choose|Available tokens/);
});

test('online question and opponent instructions follow pending actor rather than turn owner', () => {
    apply({narration:true});
    const players = [{name:'Magi',color:'RED',kind:'HUMAN',profileId:'p1'},
        {name:'Roni',color:'BLUE',kind:'HUMAN',profileId:'p2'}];
    const seat = (seatColor,profileId) => ({online:{seatColor,profileId,connected:true,canCommand:()=>true}});
    access.onAccessibleSnapshot(snapshot({players}),[],seat('RED','p1'));
    const question = {id:2,text:'Which design?',options:['First','Second']};
    const pending = {eventId:'q1',type:'QUESTION',actor:'BLUE',question};
    const asking = snapshot({players,version:2,pending,allowedCommands:['ANSWER']});
    const event = {eventId:'q1',kind:'QUESTION_SHOWN',actor:'BLUE',questionId:2};
    access.onAccessibleSnapshot(asking,[event],seat('RED','p1'));
    assert.match(liveText(),/question was presented to Roni.*Waiting for Roni/);
    assert.doesNotMatch(liveText(),/Which design|Option 1|Choose an answer/);
    access.onAccessibleSnapshot(asking,[event],seat('BLUE','p2'));
    assert.match(liveText(),/Which design.*Option 1: First.*Choose an answer/);
    assert.equal(speech.spoken.at(-1).text,liveText());
    const answer={questionId:2,selectedIndex:0,correctIndex:0,correct:true,movementDelta:1};
    access.onAccessibleSnapshot({...asking,version:3,pending:{...pending,requiresAck:true},
        lastAnswer:answer,lastAnswerEventId:'a1',allowedCommands:['ACK']},
        [{eventId:'a1',kind:'ANSWERED',actor:'BLUE',answer}],seat('RED','p1'));
    assert.match(liveText(),/Answer correct/);
    assert.doesNotMatch(liveText(),/Continue|Choose|Option 1/);
    const choosing=snapshot({players,version:4,pending:{actor:'BLUE',opponents:['RED'],eligibleTokenIds:[2]},
        allowedCommands:['SELECT_OPPONENT','SELECT_OPPONENT_TOKEN']});
    access.onAccessibleSnapshot(choosing,[],seat('BLUE','p2'));
    assert.match(liveText(),/Choose an opponent.*Choose an opponent token.*Available opponent tokens: 2.*Available opponents: Magi/);
    access.onAccessibleSnapshot(choosing,[],seat('RED','p1'));
    assert.match(liveText(),/Waiting for Roni/);
    assert.doesNotMatch(liveText(),/Choose|Available/);
    assert.equal(speech.spoken.at(-1).text,liveText());
});
