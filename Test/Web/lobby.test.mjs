// Node 22+: node --test Test/Web/lobby.test.mjs
// Offline DOM fixture + authoritative room/profile JSON replies. No production stubs.
import {test, beforeEach, afterEach} from 'node:test';
import assert from 'node:assert/strict';
import {mountLobby, renderLobby} from '../../src/Web/static/lobby.js';
import {loadAccessProfile, saveAccessProfile} from '../../src/Web/static/accessibility.js';

class Element {
    constructor(doc, tag, text = '') {
        this.ownerDocument = doc;
        this.tagName = tag.toUpperCase();
        this.children = [];
        this.dataset = {};
        this.attributes = {};
        this.listeners = new Map();
        this.text = text;
        this.value = '';
        this.checked = false;
        this.disabled = false;
        this.style = {setProperty: (key, value) => {this.style[key] = String(value);}};
    }
    append(...nodes) { for (const node of nodes) { node.parentNode = this; this.children.push(node); } }
    replaceChildren(...nodes) {
        this.children.forEach(node => { node.parentNode = undefined; });
        this.children = [];
        this.text = '';
        this.append(...nodes);
    }
    remove() {
        if (this.parentNode) this.parentNode.children = this.parentNode.children.filter(node => node !== this);
        this.parentNode = undefined;
    }
    contains(node) { return node === this || this.children.some(child => child.contains(node)); }
    set textContent(text) { this.replaceChildren(); this.text = String(text); }
    get textContent() { return this.text + this.children.map(node => node.textContent).join(''); }
    setAttribute(key, value) { this.attributes[key] = String(value); }
    getAttribute(key) { return this.attributes[key]; }
    matches(selector) {
        if (selector === 'button') return this.tagName === 'BUTTON';
        if (selector === '[data-action]') return Object.hasOwn(this.dataset, 'action');
        if (selector === 'button[data-action]') return this.tagName === 'BUTTON' && Object.hasOwn(this.dataset, 'action');
        if (selector.startsWith('[data-') && selector.endsWith(']')) {
            const key = selector.slice(6,-1).replace(/-([a-z])/g, (_,c)=>c.toUpperCase());
            return Object.hasOwn(this.dataset,key);
        }
        return false;
    }
    querySelectorAll(selector) { return descendants(this).filter(node => node.matches(selector)); }
    querySelector(selector) { return this.querySelectorAll(selector)[0] ?? null; }
    get isConnected() { return this === root || root?.contains(this) || this === this.ownerDocument.head || this.ownerDocument.head?.contains(this); }
    closest(selector) { return this.matches(selector) ? this : this.parentNode?.closest(selector); }
    focus() { this.ownerDocument.activeElement = this; }
    addEventListener(type, listener) {
        if (!this.listeners.has(type)) this.listeners.set(type, []);
        if (!this.listeners.get(type).includes(listener)) this.listeners.get(type).push(listener);
    }
    removeEventListener(type, listener) { this.listeners.set(type,(this.listeners.get(type)||[]).filter(fn=>fn!==listener)); }
    emit(type, options = {}) {
        const event = {target: this, preventDefault() {}, ...options};
        for (const listener of this.listeners.get(type) || []) listener(event);
    }
}
function descendants(root) { return root.children.flatMap(node => [node, ...descendants(node)]); }
function node(root, predicate) {
    const found = descendants(root).find(predicate);
    assert.ok(found, 'Expected DOM element');
    return found;
}
function action(root, name) { return node(root, node => node.dataset.action === name); }
function control(root, name) { return node(root, node => node.name === name); }
function form(root, name) { return node(root, node => node.tagName === 'FORM' && node.className === name); }
function click(root, name) { root.children[0].emit('click', {target: action(root, name)}); }
function deferred() {
    let resolve, reject;
    const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
    return {promise, resolve, reject};
}
async function flush() { await new Promise(resolve => setImmediate(resolve)); }

const CODE = 'ABC123';
const PROFILE = {profile: {
    profileId: 'profile-1', name: 'מגי <html>', avatarId: 'asset-a',
    tokenStyle: 'style-a', preferredTopics: ['DESIGN_PATTERNS']
}, token: 'profile-token-123'};
const SEAT = {code: CODE, token: 'seat-token-456', color: 'RED', profileId: PROFILE.profile.profileId};
const OWNER = {...PROFILE.profile, color: 'RED', kind: 'HUMAN', botLevel: null};
const GUEST = {...OWNER, profileId: 'profile-2', color: 'GREEN'};
const BOT = {...OWNER, profileId: 'bot-1', name: 'Bot BLUE', color: 'BLUE', kind: 'BOT', botLevel: 'MEDIUM', preferredTopics: []};
let root, storage, requests, polling, joined, handler, controller;
const api = {
    async request(path, method, body, token, options) {
        requests.push({path, method, body, token, signal: options?.signal});
        return handler(path, method, body, token);
    },
    pollRoom(code, token, rv, gv, callback, signal, connection) {
        const pending = deferred();
        const stream = {code, token, rv, gv, callback, signal, connection, reject: pending.reject};
        polling.push(stream);
        signal.addEventListener('abort', () => pending.resolve(), {once: true});
        return pending.promise;
    }
};
function room(overrides = {}) {
    return {code: CODE, roomVersion: 1, started: false,
        lobby: {difficulty: 'EASY', seatCount: 2, bots: []},
        players: [OWNER], connected: ['RED'], ready: [], owner: 'RED',
        pauseVotes: [], game: null, recentEvents: [], notice: null, ...overrides};
}
function receipt(r = room()) { return {...SEAT, room: r}; }
function setup(options = {profileSession: PROFILE}) {
    controller = mountLobby(root, api, result => joined.push(result), options);
    return controller;
}
function push(snapshot) { polling.at(-1).callback(snapshot); }
function saveSeat() { storage.set('tigger.roomSeat.v1', JSON.stringify(SEAT)); }
beforeEach(() => {
    const doc = {
        activeElement: null,
        createElement(tag) { return new Element(this, tag); },
        createTextNode(text) { return new Element(this, '#text', text); }
    };
    doc.head = doc.createElement('head');
    doc.getElementById = id => descendants(doc.head).find(node => node.id === id);
    root = doc.createElement('main');
    storage = new Map();
    requests = [];
    polling = [];
    joined = [];
    handler = () => { throw new Error('Unexpected request'); };
    Object.defineProperty(globalThis, 'sessionStorage', {configurable: true, value: {
        getItem: key => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value),
        removeItem: key => storage.delete(key)
    }});
    const prefs = new Map();
    Object.defineProperty(globalThis, 'localStorage', {configurable: true, value: {
        getItem: key => prefs.get(key) ?? null, setItem: (key, value) => prefs.set(key, value),
        removeItem: key => prefs.delete(key)
    }});
    Object.defineProperty(globalThis, 'location', {configurable: true, value: {
        origin: 'http://127.0.0.1:8080', pathname: '/', href: 'http://127.0.0.1:8080/?room=ABC123'
    }});
});
afterEach(() => {
    controller?.destroy();
    controller = undefined;
    delete globalThis.sessionStorage;
    delete globalThis.localStorage;
    delete globalThis.speechSynthesis;
    delete globalThis.SpeechSynthesisUtterance;
    delete globalThis.location;
});

test('entry requires real profile receipt and invitation pre-fills room code', () => {
    let openProfile = 0;
    setup({onProfileRequired: () => openProfile++});
    assert.match(root.textContent, /Choose or create a profile/);
    assert.equal(requests.length, 0);
    click(root, 'profile');
    assert.equal(openProfile, 1);
    assert.equal(controller.setProfileSession(PROFILE), true);
    assert.equal(control(root, 'roomCode').value, CODE);
    assert.match(root.textContent, /מגי <html>/); // user data remains text, not HTML
    assert.throws(() => controller.setProfileSession({profile: {}, token: 'x'}), TypeError);
});

test('create uses profile token, valid bot spec and stores only returned seat credential', async () => {
    handler = (_path, _method, body) => receipt(room({
        lobby: body.lobby, players: [OWNER, ...body.lobby.bots]
    }));
    setup();
    const editor = form(root, 'lobby-config');
    control(editor, 'seatCount').value = '3';
    control(editor, 'difficulty').value = 'HARD';
    control(editor, 'botCount').value = '1';
    assert.equal(control(editor, 'level-1').value, 'MEDIUM');
    control(editor, 'level-1').value = 'HARD';
    editor.emit('change');
    editor.emit('submit');
    await flush();
    assert.equal(requests.length, 1);
    assert.equal(requests[0].path, '/api/rooms');
    assert.equal(requests[0].token, PROFILE.token);
    const {owner, lobby} = requests[0].body;
    assert.deepEqual(owner, OWNER);
    assert.equal(lobby.difficulty, 'HARD');
    assert.equal(lobby.seatCount, 3);
    assert.equal(lobby.bots.length, 1);
    const bot = lobby.bots[0];
    assert.equal(bot.name, 'Computer 1');
    assert.equal(bot.color, 'GREEN');
    assert.equal(bot.kind, 'BOT');
    assert.equal(bot.botLevel, 'HARD');
    assert.equal(bot.avatarId, 'default');
    assert.equal(bot.tokenStyle, 'default');
    assert.deepEqual(bot.preferredTopics, []);
    assert.match(bot.profileId, /^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/i);
    assert.deepEqual(JSON.parse(storage.get('tigger.roomSeat.v1')), SEAT);
    assert.equal(polling[0].token, SEAT.token);
    assert.equal(joined.length, 0);
    assert.doesNotMatch(root.textContent, /profile-token|seat-token/);
});

test('computer count respects available seats and invalid submissions are rejected', () => {
    setup();
    const editor = form(root, 'lobby-config');
    const count = control(editor, 'botCount');
    assert.equal(count.value, '0');
    assert.equal(count.children.find(option => option.value === '2').disabled, true);
    assert.equal(control(editor, 'level-1').disabled, true);
    count.value = '2';
    editor.emit('submit');
    assert.match(root.textContent, /enough seats/);
    assert.equal(requests.length, 0);
    control(editor, 'seatCount').value = '4';
    count.value = '3';
    editor.emit('change');
    assert.equal(control(editor, 'level-3').disabled, false);
    control(editor, 'seatCount').value = '2';
    editor.emit('change');
    assert.equal(count.value, '1');
    assert.equal(control(editor, 'level-2').disabled, true);
    assert.equal(control(editor, 'level-2').parentNode.parentNode.hidden, true);
});

test('computer colors adapt to the human with independent default difficulties', async () => {
    setup();
    const editor = form(root, 'lobby-config');
    control(editor, 'seatCount').value = '4';
    control(editor, 'botCount').value = '3';
    control(editor, 'level-2').value = 'EASY';
    editor.emit('change');
    assert.match(editor.textContent, /Computer 1 · GREEN/);
    assert.match(editor.textContent, /Computer 2 · YELLOW/);
    control(editor, 'color').value = 'GREEN';
    control(editor, 'color').emit('change');
    assert.match(editor.textContent, /Computer 1 · RED/);
    assert.equal(control(editor, 'level-2').value, 'EASY');
    assert.equal(descendants(editor).some(node => node.name?.startsWith('bot-')), false);
    handler = (_path, _method, body) => ({
        ...SEAT, color: 'GREEN', room: room({
            owner: 'GREEN', connected: ['GREEN'], lobby: body.lobby,
            players: [body.owner, ...body.lobby.bots]
        })
    });
    editor.emit('submit');
    await flush();
    const {owner, lobby} = requests[0].body;
    assert.equal(owner.color, 'GREEN');
    assert.deepEqual(lobby.bots.map(bot => bot.color), ['RED', 'YELLOW', 'BLUE']);
    assert.deepEqual(lobby.bots.map(bot => bot.name), ['Computer 1', 'Computer 2', 'Computer 3']);
    assert.deepEqual(lobby.bots.map(bot => bot.botLevel), ['MEDIUM', 'EASY', 'MEDIUM']);
    assert.equal(new Set(lobby.bots.map(bot => bot.profileId)).size, 3);
    assert.equal(descendants(root).filter(node => node.dataset.playerColor && node.textContent.includes('Bot:')).length, 3);
    assert.equal(descendants(root).filter(node => node.dataset.playerColor && node.textContent.includes('Bot:'))
        .every(node => node.textContent.includes('Ready')), true);
});

test('host editing preserves existing bot identity and appearance and assigns new free colors', async () => {
    setup();
    const initial = room({lobby: {difficulty: 'EASY', seatCount: 3, bots: [BOT]},
        players: [OWNER, GUEST, BOT], connected: ['RED', 'GREEN']});
    controller.acceptReceipt(receipt(initial));
    const editor = form(root, 'lobby-config');
    assert.equal(control(editor, 'botCount').value, '1');
    assert.match(editor.textContent, /Bot BLUE · BLUE/);
    control(editor, 'seatCount').value = '4';
    control(editor, 'botCount').value = '2';
    editor.emit('change');
    assert.match(editor.textContent, /Computer 2 · YELLOW/);
    assert.equal(control(editor, 'level-2').value, 'MEDIUM');
    handler = (_path, _method, body) => room({...initial, roomVersion: 2,
        lobby: body.lobby, players: [OWNER, GUEST, ...body.lobby.bots]});
    editor.emit('submit');
    await flush();
    const {bots} = requests[0].body.lobby;
    assert.equal(requests[0].token, SEAT.token);
    assert.deepEqual(bots[0], BOT);
    assert.equal(bots[1].color, 'YELLOW');
    assert.equal(bots[1].name, 'Computer 2');
    assert.equal(bots[1].avatarId, 'default');
    assert.equal(bots[1].tokenStyle, 'default');
    assert.notEqual(bots[1].profileId, BOT.profileId);
});

test('join uses profile token and preserves fields on rejection without auto retry', async () => {
    setup();
    const join = form(root, 'lobby-join');
    control(join, 'roomCode').value = 'bad';
    join.emit('submit');
    assert.equal(requests.length, 0);
    control(join, 'roomCode').value = CODE;
    control(join, 'joinColor').value = 'YELLOW';
    handler = () => { throw Object.assign(new Error('This room is full.'), {status: 409}); };
    join.emit('submit');
    await flush();
    assert.equal(requests.length, 1);
    assert.equal(requests[0].path, '/api/rooms/' + CODE + '/join');
    assert.equal(requests[0].token, PROFILE.token);
    assert.deepEqual(requests[0].body.player, {...OWNER, color: 'YELLOW'});
    assert.equal(control(join, 'joinColor').value, 'YELLOW');
    assert.match(root.textContent, /room is full/);
    assert.equal(action(join, 'join').disabled, false);
});

test('guest cannot start or change host settings; ready uses seat bearer', async () => {
    const guestRoom = room({owner: 'GREEN', players: [GUEST, OWNER], connected: ['RED', 'GREEN']});
    handler = path => {
        if (path.endsWith('/join')) return receipt(guestRoom);
        return {...guestRoom, roomVersion: 2, ready: ['RED']};
    };
    setup();
    form(root, 'lobby-join').emit('submit');
    await flush();
    assert.equal(descendants(root).some(n => n.dataset.action === 'start'), false);
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
    click(root, 'ready');
    await flush();
    assert.equal(requests.at(-1).token, SEAT.token);
    assert.deepEqual(requests.at(-1).body, {ready: true});
    assert.equal(action(root, 'ready').getAttribute('aria-pressed'), 'true');
});

test('owner waits for all humans and receives started game exactly once', async () => {
    setup();
    controller.acceptReceipt(receipt());
    assert.equal(action(root, 'start').disabled, true);
    push(room({roomVersion: 2, players: [OWNER, GUEST], connected: ['RED', 'GREEN'], ready: ['RED']}));
    assert.equal(action(root, 'start').disabled, true);
    push(room({roomVersion: 3, players: [OWNER, GUEST], connected: ['RED', 'GREEN'], ready: ['RED', 'GREEN']}));
    assert.equal(action(root, 'start').disabled, false);
    const running = room({roomVersion: 4, started: true, players: [OWNER, GUEST],
        ready: ['RED', 'GREEN'], game: {gameId: 'game', version: 0}});
    handler = () => running;
    click(root, 'start');
    await flush();
    assert.equal(requests.length, 1);
    assert.equal(requests[0].path, '/api/rooms/' + CODE + '/start');
    assert.equal(requests[0].token, SEAT.token);
    assert.deepEqual(joined, [receipt(running)]);
    assert.equal(polling[0].signal.aborted, true);
    polling[0].callback(running);
    assert.equal(joined.length, 1);
});

test('host edits use seat token; readiness updates preserve unsaved settings', async () => {
    setup();
    controller.acceptReceipt(receipt());
    const editor = form(root, 'lobby-config');
    control(editor, 'difficulty').value = 'HARD';
    push(room({roomVersion: 2, ready: ['RED']}));
    assert.equal(form(root, 'lobby-config'), editor);
    assert.equal(control(editor, 'difficulty').value, 'HARD');
    handler = (_path, _method, body) => room({roomVersion: 3, lobby: body.lobby});
    editor.emit('submit');
    await flush();
    assert.equal(requests[0].path, '/api/rooms/' + CODE + '/lobby');
    assert.equal(requests[0].token, SEAT.token);
    assert.equal(requests[0].body.lobby.difficulty, 'HARD');
    assert.match(root.textContent, /HARD/);
});

test('fixed tournament lobby hides every setting for both seats while normal actions remain', async () => {
    setup();
    const locked = room({lobbyLocked: true, players: [OWNER, GUEST],
        connected: ['RED', 'GREEN'], ready: ['GREEN']});
    controller.acceptReceipt(receipt(locked));
    assert.match(root.textContent, /settings were fixed when the tournament was created/);
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
    assert.equal(descendants(root).some(n => n.dataset.action === 'save-settings'), false);
    for (const name of ['seatCount', 'difficulty', 'botCount', 'level-1']) {
        assert.equal(descendants(root).some(n => n.name === name), false);
    }
    handler = () => ({...locked, roomVersion: 2, ready: ['RED', 'GREEN']});
    click(root, 'ready');
    await flush();
    assert.equal(requests[0].path, '/api/rooms/' + CODE + '/ready');
    assert.equal(action(root, 'start').disabled, false);
    assert.equal(action(root, 'leave').disabled, false);
    controller.destroy();
    storage.delete("tigger.roomSeat.v1");
    setup();
    controller.acceptReceipt(receipt({...locked, owner: 'GREEN'}));
    assert.match(root.textContent, /settings were fixed/);
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
    assert.equal(descendants(root).some(n => n.dataset.action === 'start'), false);
    assert.equal(action(root, 'ready').disabled, false);
});

test('polling a locked lobby removes a draft and detached submit cannot send settings', async () => {
    setup();
    controller.acceptReceipt(receipt(room({lobbyLocked: false})));
    const editor = form(root, 'lobby-config');
    control(editor, 'difficulty').value = 'HARD';
    push(room({roomVersion: 2, lobbyLocked: true}));
    assert.match(root.textContent, /settings were fixed/);
    assert.equal(root.contains(editor), false);
    editor.emit('submit');
    await flush();
    assert.equal(requests.length, 0);
    push(room({roomVersion: 1, lobbyLocked: false}));
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
    push(room({roomVersion: 3, lobbyLocked: 'false'}));
    assert.match(root.textContent, /invalid room/);
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
});

test('leaving an editable room and joining a locked tournament removes the previous editor', async () => {
    setup();
    controller.acceptReceipt(receipt(room({lobbyLocked: false})));
    const previousEditor = form(root, 'lobby-config');
    const previousSave = action(previousEditor, 'save-settings');
    assert.equal(previousSave.disabled, false);
    control(previousEditor, 'difficulty').value = 'HARD';

    handler = () => null;
    click(root, 'leave');
    await flush();
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    const lockedCode = 'DEF456';
    const locked = room({code: lockedCode, lobbyLocked: true,
        lobby: {difficulty: 'MEDIUM', seatCount: 2, bots: []}});
    assert.equal(controller.acceptReceipt({...SEAT, code: lockedCode,
        token: 'tournament-seat-token', room: locked}), true);
    assert.match(root.textContent, /settings were fixed when the tournament was created/);
    assert.match(root.textContent, /MEDIUM/);
    assert.equal(root.contains(previousEditor), false);
    assert.equal(root.contains(previousSave), false);
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
    assert.equal(descendants(root).some(n => n.dataset.action === 'save-settings'), false);
    assert.equal(action(root, 'ready').disabled, false);
    assert.equal(action(root, 'leave').disabled, false);

    // Even a delayed event from the old form must not update the new room.
    const beforeSubmit = requests.length;
    previousEditor.emit('submit');
    await flush();
    assert.equal(requests.length, beforeSubmit);
});

test('reconnect respects a locked room; leaving allows ordinary room settings again', async () => {
    saveSeat();
    handler = () => room({roomVersion: 8, lobbyLocked: true});
    setup();
    await controller.reconnect();
    assert.match(root.textContent, /settings were fixed/);
    assert.equal(descendants(root).some(n => n.className === 'lobby-config'), false);
    handler = () => null;
    click(root, 'leave');
    await flush();
    controller.acceptReceipt(receipt(room({lobbyLocked: false})));
    assert.doesNotMatch(root.textContent, /settings were fixed/);
    assert.ok(form(root, 'lobby-config'));
    assert.equal(action(root, 'save-settings').disabled, false);
});

test('lock must be a boolean when supplied, while legacy receipts remain usable', () => {
    setup();
    for (const lobbyLocked of [null, 'true', 'false', 1, {}, []])
        assert.throws(() => controller.acceptReceipt(receipt(room({lobbyLocked}))), /invalid room/);
    assert.equal(storage.size, 0);
    controller.acceptReceipt(receipt(room()));
    assert.ok(form(root, 'lobby-config'));
});

test('old poll and command responses cannot overwrite a newer room state', async () => {
    setup();
    controller.acceptReceipt(receipt());
    const pending = deferred();
    handler = () => pending.promise;
    click(root, 'ready');
    push(room({roomVersion: 5, ready: ['RED'], players: [OWNER, GUEST], connected: ['RED', 'GREEN']}));
    pending.resolve(room({roomVersion: 2, ready: []}));
    await flush();
    assert.equal(action(root, 'ready').getAttribute('aria-pressed'), 'true');
    assert.match(root.textContent, /2\/2 seats/);
    push(room({roomVersion: 3}));
    assert.match(root.textContent, /2\/2 seats/);
});

test('reconnect restores exactly the saved seat using seat token and does not create/join', async () => {
    saveSeat();
    handler = () => room({roomVersion: 8});
    setup({});
    assert.match(root.textContent, /seat is saved/);
    await controller.reconnect();
    assert.equal(requests.length, 0);
    assert.equal(action(root, 'reconnect').disabled, true);
    assert.equal(controller.setProfileSession(PROFILE), true);
    await controller.reconnect();
    assert.equal(requests.length, 1);
    assert.equal(requests[0].path, '/api/rooms/' + CODE + '/reconnect');
    assert.equal(requests[0].token, SEAT.token);
    assert.equal(polling[0].rv, 8);
    assert.deepEqual(JSON.parse(storage.get('tigger.roomSeat.v1')), SEAT);
});

test('leaving cancels poll before sending and clears seat only after successful response', async () => {
    setup();
    controller.acceptReceipt(receipt());
    const pending = deferred();
    handler = () => pending.promise;
    click(root, 'leave');
    assert.equal(polling[0].signal.aborted, true);
    assert.deepEqual(JSON.parse(storage.get('tigger.roomSeat.v1')), SEAT);
    pending.reject(new Error('Connection lost'));
    await flush();
    assert.equal(polling.length, 2);
    assert.deepEqual(JSON.parse(storage.get('tigger.roomSeat.v1')), SEAT);
    handler = () => null;
    click(root, 'leave');
    await flush();
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    assert.match(root.textContent, /You left the room/);
    assert.equal(polling.at(-1).signal.aborted, true);
});

test('poll failure leaves reconnect available and destroy aborts pending requests', async () => {
    setup();
    controller.acceptReceipt(receipt());
    polling[0].reject(new Error('Disconnected'));
    await flush();
    assert.match(root.textContent, /Reconnect to continue/);
    assert.equal(action(root, 'reconnect').disabled, false);
    const pending = deferred();
    handler = () => pending.promise;
    click(root, 'reconnect');
    controller.destroy();
    assert.equal(requests[0].signal.aborted, true);
    pending.resolve(room({roomVersion: 9}));
    await flush();
    assert.equal(root.children.length, 0);
    assert.equal(joined.length, 0);
});

test('foreign or invalid receipts are rejected instead of adopting another identity', () => {
    setup();
    assert.throws(() => controller.acceptReceipt({...receipt(), profileId: 'profile-2'}), /invalid seat/);
    assert.throws(() => controller.acceptReceipt(receipt(room({code: 'OTHER1'}))), /invalid room/);
    assert.equal(storage.size, 0);
});

test('rendered invitation contains only the room code; same-name players are distinguishable', () => {
    renderLobby(root, room({players: [OWNER, GUEST], connected: ['RED', 'GREEN']}), 'RED');
    const link = node(root, n => n.tagName === 'A');
    assert.equal(link.href, 'http://127.0.0.1:8080/?room=ABC123');
    assert.match(root.textContent, /מגי <html> \(RED\)/);
    assert.match(root.textContent, /מגי <html> \(GREEN\)/);
    assert.doesNotMatch(root.textContent, /seat-token|profile-token/);
});

test('rendering updated room preserves focus when the action remains available', () => {
    renderLobby(root, room(), 'RED');
    action(root, 'ready').focus();
    renderLobby(root, room({roomVersion: 2, ready: ['RED']}), 'RED');
    assert.equal(root.ownerDocument.activeElement, action(root, 'ready'));
    assert.equal(action(root, 'ready').textContent, 'Not ready');
});

test('guest starts only after the authoritative started snapshot, without sending start', () => {
    setup();
    const waiting = room({owner: 'GREEN', players: [OWNER, GUEST], connected: ['RED', 'GREEN']});
    controller.acceptReceipt(receipt(waiting));
    const running = {...waiting, roomVersion: 2, started: true, game: {gameId: 'game', version: 0}};
    push(running);
    assert.deepEqual(joined, [receipt(running)]);
    assert.equal(requests.length, 0);
    assert.equal(polling[0].signal.aborted, true);
});

test('authorized room conflict updates state once without resubmitting the action', async () => {
    setup();
    controller.acceptReceipt(receipt());
    handler = () => { throw Object.assign(new Error('The game state has changed.'), {
        status: 409, snapshot: room({roomVersion: 2, ready: ['RED']})
    }); };
    action(root, 'ready').focus();
    click(root, 'ready');
    await flush();
    assert.equal(requests.length, 1);
    assert.equal(action(root, 'ready').getAttribute('aria-pressed'), 'true');
    assert.equal(root.ownerDocument.activeElement, action(root, 'ready'));
    assert.match(root.textContent, /game state has changed/);
});

test('a delayed action after a poll error cannot restore an older room version', async () => {
    setup();
    controller.acceptReceipt(receipt());
    const pending = deferred();
    handler = () => pending.promise;
    click(root, 'ready');
    push(room({roomVersion: 5, ready: ['RED']}));
    polling[0].reject(new Error('Disconnected'));
    await flush();
    pending.resolve(room({roomVersion: 2}));
    await flush();
    assert.match(root.textContent, /seat is saved/);
    assert.equal(polling.length, 1);
    handler = () => room({roomVersion: 5, ready: ['RED']});
    await controller.reconnect();
    assert.equal(action(root, 'ready').getAttribute('aria-pressed'), 'true');
    assert.equal(polling.at(-1).rv, 5);
});

test('different active profile cannot reuse another profile seat or hand off a game', async () => {
    saveSeat();
    const other = {profile: {...PROFILE.profile, profileId: 'another'}, token: 'other-profile-token'};
    setup({profileSession: other});
    await controller.reconnect();
    assert.equal(requests.length, 0);
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    assert.equal(joined.length, 0);
    assert.ok(action(root, 'join'));
});

test('switching profiles or logging out invalidates the active seat and poll', () => {
    setup();
    controller.acceptReceipt(receipt());
    const oldPoll = polling[0];
    assert.equal(controller.setProfileSession(null), true);
    assert.equal(oldPoll.signal.aborted, true);
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    oldPoll.callback(room({roomVersion: 4, started: true, game: {gameId: 'game', version: 1}}));
    assert.equal(joined.length, 0);
    assert.equal(requests.length, 0);
});

test('malformed room leaves prior valid state and persisted seat unchanged', () => {
    setup();
    assert.throws(() => controller.acceptReceipt(receipt(room({players: [OWNER, null]}))), /invalid room/);
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    controller.acceptReceipt(receipt());
    const before = storage.get('tigger.roomSeat.v1');
    push(room({roomVersion: 2, players: [OWNER, null]}));
    assert.equal(storage.get('tigger.roomSeat.v1'), before);
    assert.match(root.textContent, /1\/2 seats/);
    push(room({roomVersion: 3, players: [OWNER, GUEST], connected: ['RED', 'GREEN']}));
    assert.match(root.textContent, /2\/2 seats/);
});

test('invitation link retains keyboard focus after room update', () => {
    setup();
    controller.acceptReceipt(receipt());
    const before = action(root, 'invite-link');
    before.focus();
    push(room({roomVersion: 2, ready: ['RED']}));
    const after = action(root, 'invite-link');
    assert.notEqual(before, after);
    assert.equal(root.ownerDocument.activeElement, after);
});

test('discard saved seat attempts server leave and permits new rooms even if offline', async () => {
    saveSeat();
    setup();
    handler = () => { throw new Error('Offline'); };
    click(root, 'discard-seat');
    await flush();
    assert.equal(requests[0].path, '/api/rooms/' + CODE + '/leave');
    assert.equal(requests[0].token, SEAT.token);
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    assert.match(root.textContent, /discarded locally/);
    assert.ok(action(root, 'join'));
});

test('profile switch invalidates in-flight join receipt even if a transport ignores abort', async () => {
    setup();
    const pending = deferred();
    handler = () => pending.promise;
    control(root, 'roomCode').value = CODE;
    form(root, 'lobby-join').emit('submit');
    assert.equal(requests.length, 1);
    const other = {profile: {...PROFILE.profile, profileId: 'different'}, token: 'new-profile-token'};
    assert.equal(controller.setProfileSession(other), true);
    assert.equal(requests[0].signal.aborted, true);
    pending.resolve(receipt());
    await flush();
    assert.equal(storage.has('tigger.roomSeat.v1'), false);
    assert.equal(joined.length, 0);
    assert.ok(action(root, 'join'));
});

test('malformed game snapshots cannot persist a seat, replace a valid room or hand off', () => {
    setup();
    const malformed = [
        ...[false, 0, '', true, null, undefined, [], {}, {gameId: '', version: 1},
            {gameId: '  ', version: 1}, {gameId: 'game'}, {gameId: 'game', version: -1},
            {gameId: 'game', version: 1.5}, {gameId: 'game', version: '1'}]
            .map(game => ({started: true, game})),
        ...[false, 0, '', undefined, {gameId: 'game', version: 1}]
            .map(game => ({started: false, game})),
        {started: 'true', game: {gameId: 'game', version: 1}},
        {started: true, game: {gameId: '00000000-0000-4000-8000-000000000001',
            version: 2, lastRoll: null, saveStatus: {gameId: '00000000-0000-4000-8000-000000000001',
                version: 1, state: 'SUCCESS'}}},
        {started: true, game: {gameId: '00000000-0000-4000-8000-000000000001',
            version: 2, lastRoll: null}}
    ];
    for (const fields of malformed) {
        assert.throws(() => controller.acceptReceipt(receipt(room(fields))), /invalid room/);
        assert.equal(storage.has('tigger.roomSeat.v1'), false);
        assert.equal(joined.length, 0);
    }
    controller.acceptReceipt(receipt(room({roomVersion: 1, ready: ['RED']})));
    const before = storage.get('tigger.roomSeat.v1');
    for (const fields of malformed) {
        push(room({roomVersion: 10, ready: [], ...fields}));
        assert.equal(storage.get('tigger.roomSeat.v1'), before);
        assert.equal(action(root, 'ready').getAttribute('aria-pressed'), 'true');
        assert.equal(joined.length, 0);
    }
    // Invalid high versions must not prevent a subsequent valid, lower version.
    push(room({roomVersion: 2, started: true, game: {gameId: 'game', version: 0}}));
    assert.equal(joined.length, 1);
    assert.equal(joined[0].room.game.gameId, 'game');
});


test('lobby applies profile preferences and announces meaningful updates only with enabled narration', async () => {
    const base = loadAccessProfile(PROFILE.profile.profileId);
    const spoken = [];
    let cancellations = 0;
    globalThis.SpeechSynthesisUtterance = class {constructor(text) {this.text = text;}};
    globalThis.speechSynthesis = {
        getVoices: () => [{lang:'en-US'}],
        speak: utterance => spoken.push(utterance.text),
        cancel: () => {cancellations++;}
    };
    assert.equal(saveAccessProfile({...base,textPercent:200,highContrast:true,keyboardHints:true}, PROFILE.profile.profileId),true);
    const handle = setup();
    assert.equal(root.dataset.highContrast,'true');
    assert.equal(root.style['--tigger-text-size'],'200%');
    assert.equal(root.querySelector('[data-access-key-hints]').hidden,false);
    handle.acceptReceipt(receipt());
    assert.equal(spoken.length,0,'Never force speech for a disabled preference');
    handle.setAccessProfile({...base,narration:true,textPercent:150});
    push(room({roomVersion:2,players:[OWNER,GUEST],connected:['RED','GREEN']}));
    assert.equal(spoken.length,1);
    assert.match(spoken[0], /2 of 2 seats occupied/);
    push(room({roomVersion:3,players:[OWNER,GUEST],connected:['RED','GREEN']}));
    assert.equal(spoken.length,1,'Presence refresh without a meaningful change must not repeat narration');
    const before = cancellations;
    handle.setProfileSession({profile:{...PROFILE.profile,profileId:'other'},token:'other-profile-token'});
    assert.ok(cancellations>before);
    assert.equal(root.dataset.highContrast,'false');
    assert.equal(root.style['--tigger-text-size'],'100%');
    assert.equal(root.querySelector('[data-access-live]').textContent,'');
    assert.ok(polling[0].signal.aborted);
    const beforeExit = cancellations;
    handle.destroy();
    assert.ok(cancellations>beforeExit);
});

test('roster updates reuse the player order and request no assets outside the allowlist',()=>{
    const players=[{...OWNER,avatarId:'tiger'},{...GUEST,avatarId:'../../untrusted'}];
    for (const busy of [true,false]) {
        renderLobby(root,room({players}),OWNER.color,{busy});
        const images=descendants(root).filter(n=>n.tagName==='IMG');
        assert.deepEqual(images.map(n=>n.src),['/avatars/tiger.png','/avatars/default.png']);
        assert.ok(images.every(n=>n.alt===''));
        assert.equal(requests.length,0);
    }
});

test('disconnected lobby seat displays reconnect and prevents ready/start until reconnected', async () => {
    setup();
    controller.acceptReceipt(receipt());
    push(room({roomVersion:2, connected:[]}));
    assert.equal(action(root, 'ready').disabled, true);
    assert.equal(action(root, 'start').disabled, true);
    assert.equal(action(root, 'reconnect').disabled, false);
    handler = () => room({roomVersion:3, connected:['RED']});
    await controller.reconnect();
    assert.equal(action(root, 'ready').disabled, false);
    assert.equal(requests.at(-1).path, '/api/rooms/' + CODE + '/reconnect');
    polling.at(-1).connection(false);
    assert.equal(action(root, 'ready').disabled, true);
    assert.equal(action(root, 'reconnect').disabled, false);
    polling.at(-1).connection(true);
    assert.equal(action(root, 'ready').disabled, false);
});
