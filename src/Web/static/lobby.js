import {avatarImage} from './avatar.js';
// Lobby view only, using the authoritative RoomSnapshot/JoinReceipt contracts.
// The profile screen supplies a ProfileReceipt; it owns profile identity and asset IDs.
import {isNewerRoomSnapshot, validSnapshotPresentation, validLobbyLock} from './api.js';
import {loadAccessProfile, applyAccessProfile, narrate, stopAccessibleFeedback} from './accessibility.js';

const SEAT_KEY = 'tigger.roomSeat.v1';
const COLORS = ['RED', 'GREEN', 'YELLOW', 'BLUE'];
const LEVELS = ['EASY', 'MEDIUM', 'HARD'];
const validCode = code => typeof code === 'string' && /^[A-Za-z0-9]{6,8}$/.test(code);
const validVersion = version => Number.isSafeInteger(version) && version >= 0;

function element(doc, tag, text) {
    const node = doc.createElement(tag);
    if (text !== undefined) node.textContent = text;
    return node;
}
function button(doc, text, action, disabled = false) {
    const node = element(doc, 'button', text);
    node.type = 'button';
    node.dataset.action = action;
    node.disabled = disabled;
    return node;
}
function select(doc, name, label, values, value) {
    const row = element(doc, 'label', label);
    const control = element(doc, 'select');
    control.name = name;
    for (const option of values) {
        const item = element(doc, 'option', String(option));
        item.value = String(option);
        control.append(item);
    }
    control.value = String(value);
    row.append(control);
    return {row, control};
}
function input(doc, name, label, value = '') {
    const row = element(doc, 'label', label);
    const control = element(doc, 'input');
    control.name = name;
    control.value = value;
    row.append(control);
    return {row, control};
}
function status(doc, text = '') {
    const node = element(doc, 'p', text);
    node.setAttribute('role', 'status');
    node.setAttribute('aria-live', 'polite');
    return node;
}

function storedSeat() {
    try {
        const value = JSON.parse(globalThis.sessionStorage.getItem(SEAT_KEY));
        return validSeat(value) ? {code: value.code, token: value.token,
            color: value.color, profileId: value.profileId} : null;
    } catch { return null; }
}
function validSeat(value) {
    return !!value && validCode(value.code) && COLORS.includes(value.color)
        && typeof value.profileId === 'string' && !!value.profileId
        && typeof value.token === 'string' && /^[A-Za-z0-9._~+/-]+={0,2}$/.test(value.token)
        && value.token.length <= 512;
}
function persistSeat(seat) {
    try {
        // Never store profile bearer, snapshots or personal history with the seat.
        globalThis.sessionStorage.setItem(SEAT_KEY, JSON.stringify({
            code: seat.code, token: seat.token, color: seat.color, profileId: seat.profileId
        }));
        return true;
    } catch { return false; }
}
function clearSeat() {
    try { globalThis.sessionStorage.removeItem(SEAT_KEY); } catch { /* storage unavailable */ }
}

function shareLink(code) {
    // Start from the current app path, not its query/hash (which may be unrelated).
    const url = new URL(globalThis.location.origin);
    url.pathname = globalThis.location.pathname;
    url.searchParams.set('room', code);
    return url.href;
}
function invitedCode() {
    try {
        const code = new URL(globalThis.location.href).searchParams.get('room');
        return validCode(code) ? code : '';
    } catch { return ''; }
}
function validProfile(receipt) {
    const p = receipt?.profile;
    return typeof receipt?.token === 'string' && !!receipt.token && p
        && typeof p.profileId === 'string' && !!p.profileId
        && typeof p.name === 'string' && !!p.name.trim()
        && typeof p.avatarId === 'string' && !!p.avatarId
        && typeof p.tokenStyle === 'string' && !!p.tokenStyle
        && Array.isArray(p.preferredTopics) && p.preferredTopics.length <= 3
        && new Set(p.preferredTopics).size === p.preferredTopics.length;
}
function humanPlayer(profile, color) {
    if (!COLORS.includes(color)) throw new Error('Choose a player color.');
    return {
        profileId: profile.profileId, name: profile.name, color, kind: 'HUMAN',
        botLevel: null, preferredTopics: [...profile.preferredTopics],
        avatarId: profile.avatarId, tokenStyle: profile.tokenStyle
    };
}
function botId() {
    // getRandomValues also works on private LAN HTTP, where randomUUID may be absent.
    const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    const hex = [...bytes].map(byte => byte.toString(16).padStart(2, '0')).join('');
    return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16),
        hex.slice(16, 20), hex.slice(20)].join('-');
}
function humanColors(snapshot) {
    return snapshot.players.filter(player => player.kind === 'HUMAN').map(player => player.color);
}
function canEditLobby(snapshot, color) {
    return !!snapshot && !snapshot.started && snapshot.owner === color && snapshot.lobbyLocked !== true;
}
function readyToStart(snapshot) {
    return !snapshot.started && snapshot.players.length === snapshot.lobby.seatCount
        && snapshot.players.every(player => player.kind === 'BOT'
            || (snapshot.ready.includes(player.color) && snapshot.connected.includes(player.color)));
}
function validPlayer(player) {
    return !!player && typeof player.profileId === 'string' && !!player.profileId
        && typeof player.name === 'string' && !!player.name.trim()
        && COLORS.includes(player.color) && ['HUMAN', 'BOT'].includes(player.kind)
        && (player.kind === 'BOT' ? LEVELS.includes(player.botLevel) : player.botLevel === null)
        && typeof player.avatarId === 'string' && !!player.avatarId
        && typeof player.tokenStyle === 'string' && !!player.tokenStyle
        && Array.isArray(player.preferredTopics) && player.preferredTopics.length <= 3
        && player.preferredTopics.every(topic => typeof topic === 'string' && !!topic)
        && new Set(player.preferredTopics).size === player.preferredTopics.length;
}
function uniqueSeats(players) {
    return new Set(players.map(p => p.color)).size === players.length
        && new Set(players.map(p => p.profileId)).size === players.length;
}
function validColors(values, humans) {
    return Array.isArray(values) && new Set(values).size === values.length
        && values.every(color => humans.includes(color));
}
function validRoomGame(room) {
    if (!Object.hasOwn(room, 'game')) return false;
    if (room.started === false) return room.game === null;
    const game = room.game;
    return room.started === true && game !== null && typeof game === 'object'
        && !Array.isArray(game) && typeof game.gameId === 'string' && !!game.gameId.trim()
        && validVersion(game.version) && validSnapshotPresentation(game);
}
function validateRoom(room, seat) {
    if (!room || room.code !== seat.code || !validVersion(room.roomVersion)
            || !validLobbyLock(room)
            || !room.lobby || ![2, 3, 4].includes(room.lobby.seatCount)
            || !LEVELS.includes(room.lobby.difficulty) || !Array.isArray(room.lobby.bots)
            || !room.lobby.bots.every(p => validPlayer(p) && p.kind === 'BOT')
            || !uniqueSeats(room.lobby.bots)
            || !Array.isArray(room.players) || room.players.length < 1
            || room.players.length > room.lobby.seatCount
            || !room.players.every(validPlayer) || !uniqueSeats(room.players)
            || !room.players.some(p => p.color === room.owner && p.kind === 'HUMAN')
            || !validColors(room.connected, humanColors(room)) || !validColors(room.ready, humanColors(room))
            || !validColors(room.pauseVotes, humanColors(room))
            || !Array.isArray(room.recentEvents) || (room.notice != null && typeof room.notice !== 'string')
            || !validRoomGame(room)
            || !room.players.some(p => p.profileId === seat.profileId && p.color === seat.color && p.kind === 'HUMAN')) {
        throw new Error('The server returned an invalid room or seat.');
    }
}
function preserveFocus(root, render) {
    const doc = root.ownerDocument;
    const focused = doc.activeElement;
    const action = focused && root.contains(focused) ? focused.dataset.action : null;
    render();
    if (action) {
        const next = [...root.querySelectorAll('[data-action]')].find(node => node.dataset.action === action);
        if (next && !next.disabled) next.focus();
    }
}

/** Render only the authoritative room state; no requests or local membership mutations. */
export function renderLobby(root, roomSnapshot, myColor, {busy = false, online = true} = {}) {
    const doc = root.ownerDocument;
    const owner = roomSnapshot.owner === myColor;
    preserveFocus(root, () => {
        const heading = element(doc, 'h2', 'Room ' + roomSnapshot.code);
        const share = element(doc, 'p', 'Invite link: ');
        const link = element(doc, 'a', shareLink(roomSnapshot.code));
        link.href = shareLink(roomSnapshot.code);
        link.dataset.action = "invite-link";
        share.append(link);
        const summary = element(doc, 'p',
            roomSnapshot.lobby.difficulty + ' · ' + roomSnapshot.players.length + '/' + roomSnapshot.lobby.seatCount + ' seats');
        const roster = element(doc, 'ul');
        roster.className = 'lobby-roster';
        for (const player of roomSnapshot.players) {
            const item = element(doc, 'li');
            item.dataset.playerColor = player.color;
            const title = element(doc, 'strong', player.name + ' (' + player.color + ')');
            const details = [
                player.color === myColor ? 'You' : '',
                player.color === roomSnapshot.owner ? 'Host' : '',
                player.kind === 'BOT' ? 'Bot: ' + player.botLevel
                    : roomSnapshot.connected.includes(player.color) ? 'Human · Connected' : 'Human · Disconnected',
                player.kind === 'BOT' || roomSnapshot.ready.includes(player.color) ? 'Ready' : 'Not ready',
                'Avatar: ' + player.avatarId, 'Token: ' + player.tokenStyle
            ].filter(Boolean);
            item.append(avatarImage(doc, player.avatarId), title, element(doc, 'p', details.join(' · ')));
            roster.append(item);
        }
        const explanation = element(doc, 'p', roomSnapshot.started ? 'Game started.'
            : owner ? (readyToStart(roomSnapshot) ? 'Everyone is ready.' : 'Waiting for all seats to be filled and players ready.')
                : 'The host starts the game when everyone is ready.');
        const actions = element(doc, 'div');
        actions.className = 'lobby-actions';
        actions.append(button(doc, 'Copy invite link', 'copy'));
        if (!roomSnapshot.started) {
            const isReady = roomSnapshot.ready.includes(myColor);
            const connected = online && roomSnapshot.connected.includes(myColor);
            if (!connected) {
                actions.append(element(doc, 'p', 'Connection lost or seat disconnected. Reconnect to continue.'),
                    button(doc, 'Reconnect', 'reconnect', busy));
            }
            const ready = button(doc, isReady ? 'Not ready' : 'Ready', 'ready', busy || !connected);
            ready.setAttribute('aria-pressed', String(isReady));
            actions.append(ready);
            if (owner) actions.append(button(doc, 'Start game', 'start', busy || !connected || !readyToStart(roomSnapshot)));
        }
        actions.append(button(doc, 'Leave room', 'leave', busy));
        const locked = !roomSnapshot.started && roomSnapshot.lobbyLocked === true
            ? [element(doc, 'p', 'Room settings were fixed when the tournament was created.')] : [];
        root.replaceChildren(heading, share, summary, ...locked, roster, explanation, actions);
    });
}

function lobbyEditor(doc, {humans, lobby, title, onSubmit, busy = false, create = false}) {
    const form = element(doc, 'form');
    form.className = 'lobby-config';
    form.append(element(doc, 'h3', title));
    const seats = select(doc, 'seatCount', 'Total seats ', [2, 3, 4], lobby.seatCount);
    const difficulty = select(doc, 'difficulty', 'Game difficulty ', LEVELS, lobby.difficulty);
    form.append(seats.row, difficulty.row);
    let color;
    if (create) {
        color = select(doc, 'color', 'Your color ', COLORS, humans[0]);
        form.append(color.row);
    }
    const bots = element(doc, 'fieldset');
    bots.append(element(doc, 'legend', 'Optional computer players'));
    const botCount = select(doc, 'botCount', 'Number of computer players ', [0, 1, 2, 3], lobby.bots.length);
    bots.append(botCount.row);
    const drafts = [...lobby.bots];
    const controls = Array.from({length: 3}, (_, index) => {
        const row = element(doc, 'div');
        const name = element(doc, 'p');
        const level = select(doc, 'level-' + (index + 1), 'Bot difficulty ', LEVELS,
            drafts[index]?.botLevel || 'MEDIUM');
        row.append(name, level.row);
        bots.append(row);
        return {row, name, level: level.control};
    });
    form.append(bots);
    const note = status(doc);
    const submit = button(doc, create ? 'Create room' : 'Save room settings', 'save-settings', busy);
    submit.type = 'submit';
    form.append(note, submit);

    function currentHumans() { return create ? [color.control.value] : humans; }
    function botName(index) { return drafts[index]?.name ?? 'Computer ' + (index + 1); }
    function assignedColors(count) {
        const used = new Set(currentHumans());
        const assigned = Array.from({length: count}, (_, index) => {
            const previous = drafts[index]?.color;
            if (!COLORS.includes(previous) || used.has(previous)) return null;
            used.add(previous);
            return previous;
        });
        // Preserve existing bot colors where possible, then fill unused colors.
        return assigned.map(candidate => {
            if (candidate) return candidate;
            const available = COLORS.find(value => !used.has(value));
            used.add(available);
            return available;
        });
    }
    function updateControls() {
        const max = Math.max(0, Math.min(3, Number(seats.control.value) - currentHumans().length));
        for (const option of botCount.control.children) option.disabled = Number(option.value) > max;
        if (Number(botCount.control.value) > max) botCount.control.value = String(max);
        botCount.control.disabled = busy || max === 0;
        const count = Number(botCount.control.value);
        const assigned = assignedColors(count);
        controls.forEach(({row, name, level}, index) => {
            row.hidden = index >= count;
            level.disabled = busy || row.hidden;
            if (!row.hidden) {
                name.textContent = botName(index) + ' · ' + assigned[index] + ' (automatic)';
                level.setAttribute('aria-label', botName(index) + ' difficulty');
            }
        });
    }
    color?.control.addEventListener('change', updateControls);
    form.addEventListener('change', updateControls);
    updateControls();
    form.addEventListener('submit', event => {
        event.preventDefault();
        if (busy || submit.disabled) return;
        try {
            const count = Number(seats.control.value);
            const numberOfBots = Number(botCount.control.value);
            if (![2, 3, 4].includes(count) || !Number.isInteger(numberOfBots)
                    || numberOfBots < 0 || numberOfBots > 3
                    || count < currentHumans().length + numberOfBots) {
                throw new Error('Choose enough seats for the human and computer players.');
            }
            const assigned = assignedColors(numberOfBots);
            if (!LEVELS.includes(difficulty.control.value)
                    || currentHumans().some(candidate => !COLORS.includes(candidate))
                    || assigned.some(candidate => !COLORS.includes(candidate))
                    || controls.slice(0, numberOfBots).some(pair => !LEVELS.includes(pair.level.value))) {
                throw new Error('Choose valid colors and difficulties.');
            }
            const spec = {
                difficulty: difficulty.control.value, seatCount: count,
                bots: assigned.map((candidate, index) => {
                    const bot = drafts[index] || {
                        profileId: botId(), name: botName(index), kind: 'BOT',
                        preferredTopics: [], avatarId: 'default', tokenStyle: 'default'
                    };
                    const updated = {...bot, color: candidate, botLevel: controls[index].level.value};
                    drafts[index] = updated;
                    return updated;
                })
            };
            note.textContent = '';
            onSubmit(spec, color?.control.value);
        } catch (error) { note.textContent = error.message; }
    });
    return form;
}

/**
 * Before mount, the caller can supply options.profileSession (verified ProfileReceipt)
 * from the profile screen, or call the returned setProfileSession later. No fabricated
 * profile IDs or asset IDs. onJoined receives the latest JoinReceipt once the game
 * actually starts; the lobby itself owns pre-start readiness and waiting.
 */
export function mountLobby(root, api, onJoined, options = {}) {
    if (typeof api?.request !== 'function' || typeof api?.pollRoom !== 'function' || typeof onJoined !== 'function') {
        throw new TypeError('Lobby requires the API and a game transition callback.');
    }
    const doc = root.ownerDocument;
    const lifecycle = new AbortController();
    let sessionRequests = new AbortController();
    let profileSession = options.profileSession || null;
    let access = loadAccessProfile(validProfile(profileSession) ? profileSession.profile.profileId : null);
    let seat = storedSeat();
    const ownsSeat = () => !!seat && validProfile(profileSession)
        && seat.profileId === profileSession.profile.profileId && seat.token !== profileSession.token;
    // Never send a credential belonging to a different signed-in profile.
    if (seat && validProfile(profileSession) && !ownsSeat()) {
        clearSeat();
        seat = null;
    }
    let snapshot = null;
    let lastRoom = null;
    let poll;
    let busy = false;
    let online = true;
    let handedOff = false;
    let editorKey = '';
    const frame = element(doc, 'section');
    frame.className = 'tigger-lobby';
    const message = status(doc);
    const roomStatus = status(doc);
    const content = element(doc, 'div');
    const roomView = element(doc, 'div');
    const settings = element(doc, 'div');
    frame.append(message, roomStatus, content);
    root.replaceChildren(frame);

    const alive = () => !lifecycle.signal.aborted;
    // Accessibility is optional feedback, not part of accepting a server state.
    // A failed browser speech implementation must never abort an online action.
    let sharedFeedback = false;
    function applyAccess() {
        try {
            applyAccessProfile(root, access);
            sharedFeedback = true;
        } catch {
            sharedFeedback = false;
        }
        // The accessibility module owns the live region when it is available.
        // Keep local status messages visible, without two competing announcements.
        for (const node of [message, roomStatus]) node.setAttribute('aria-live', sharedFeedback ? 'off' : 'polite');
    }
    function stopFeedback() {
        try { stopAccessibleFeedback(); } catch { /* optional browser audio */ }
        sharedFeedback = false;
    }
    function announce(text) {
        if (!sharedFeedback || !alive() || handedOff || !text) return;
        try { narrate(text); } catch { /* never invalidate room state */ }
    }
    function say(text) {
        if (!alive() || handedOff || message.textContent === text) return;
        message.textContent = text;
        announce(text);
    }
    applyAccess();
    async function request(path, method, body, token) {
        const scope = sessionRequests;
        const response = await api.request(path, method, body, token, {signal: scope.signal});
        if (!alive() || scope !== sessionRequests || scope.signal.aborted) {
            throw new DOMException('Profile session changed.', 'AbortError');
        }
        return response;
    }
    function stopPoll() { poll?.abort(); poll = undefined; }
    function errorText(error) { return error?.message || 'Unable to complete the request.'; }

    function showEntry() {
        if (!alive()) return;
        roomStatus.textContent = '';
        content.className = 'lobby-entry';
        content.replaceChildren(element(doc, 'h2', 'Play online'));
        if (seat) {
            content.append(element(doc, 'p', 'A seat is saved for room ' + seat.code + '.'),
                button(doc, 'Reconnect', 'reconnect', busy || !ownsSeat()),
                button(doc, 'Discard saved seat', 'discard-seat', busy));
            if (!ownsSeat()) content.append(element(doc, 'p', 'Choose the matching profile to reconnect.'));
            if (typeof options.onProfileRequired === 'function') {
                content.append(button(doc, 'Change profile', 'profile', busy));
            }
            return;
        }
        if (!validProfile(profileSession)) {
            content.append(element(doc, 'p', 'Choose or create a profile before joining a room.'));
            const action = button(doc, 'Choose profile', 'profile', typeof options.onProfileRequired !== 'function');
            content.append(action);
            return;
        }
        const profile = profileSession.profile;
        content.append(element(doc, 'p', 'Playing as ' + profile.name + ' · Avatar: '
            + profile.avatarId + ' · Token: ' + profile.tokenStyle));
        if (typeof options.onProfileRequired === 'function') {
            content.append(button(doc, 'Change profile', 'profile'));
        }
        const join = element(doc, 'form');
        join.className = 'lobby-join';
        join.append(element(doc, 'h3', 'Join a room'));
        const code = input(doc, 'roomCode', 'Room code ', invitedCode());
        code.control.required = true;
        code.control.maxLength = 8;
        code.control.autocomplete = 'off';
        const color = select(doc, 'joinColor', 'Your color ', COLORS, COLORS[0]);
        const joinButton = button(doc, 'Join room', 'join', busy);
        joinButton.type = 'submit';
        join.append(code.row, color.row, joinButton);
        join.addEventListener('submit', event => {
            event.preventDefault();
            const value = code.control.value.trim();
            if (!validCode(value)) return say('Enter a room code of 6–8 letters or numbers.');
            if (busy || seat || !validProfile(profileSession)) return;
            void run(async () => acceptReceipt(await request('/api/rooms/' + value + '/join',
                'POST', {player: humanPlayer(profileSession.profile, color.control.value)}, profileSession.token)));
        });
        content.append(join, lobbyEditor(doc, {
            humans: [COLORS[0]], lobby: {difficulty: 'EASY', seatCount: 2, bots: []},
            title: 'Create a room', create: true, busy,
            onSubmit: (lobby, chosen) => {
                if (busy || seat || !validProfile(profileSession)) return;
                void run(async () => acceptReceipt(await request('/api/rooms', 'POST',
                    {lobby, owner: humanPlayer(profileSession.profile, chosen)}, profileSession.token)));
            }
        }));
    }

    function showRoom() {
        if (!alive() || !snapshot || handedOff) return;
        if (!content.contains(roomView)) {
            content.className = "";
            content.replaceChildren(roomView, settings);
            settings.replaceChildren();
            editorKey = '';
        }
        renderLobby(roomView, snapshot, seat.color, {busy, online});
        const humans = snapshot.players.filter(player => player.kind === 'HUMAN');
        const readyCount = humans.filter(player => snapshot.ready.includes(player.color)
            && snapshot.connected.includes(player.color)).length;
        const announcement = snapshot.players.length + ' of ' + snapshot.lobby.seatCount
            + ' seats occupied. ' + readyCount + ' of ' + humans.length + ' human players ready and connected.';
        if (roomStatus.textContent !== announcement) {
            roomStatus.textContent = announcement;
            announce(announcement);
        }
        const editable = canEditLobby(snapshot, seat.color);
        // Preserve an unsaved draft while readiness/presence updates arrive.
        const key = editable ? JSON.stringify([snapshot.code, snapshot.lobby, humanColors(snapshot)]) : '';
        if (key !== editorKey || (editable && !settings.children.length)) {
            editorKey = key;
            settings.replaceChildren();
            if (editable) settings.append(lobbyEditor(doc, {
                humans: humanColors(snapshot), lobby: snapshot.lobby,
                title: 'Host settings',
                onSubmit: lobby => {
                    // Ignore even a detached editor's queued submit after a lock or room change.
                    if (busy || !online || !seat || !snapshot.connected.includes(seat.color) || !canEditLobby(snapshot, seat.color) || editorKey !== key) return;
                    void roomAction('lobby', {lobby});
                }
            }));
        }
        for (const node of settings.querySelectorAll('button, input, select')) node.disabled = busy || !online || !snapshot.connected.includes(seat.color);
    }
    function handoff() {
        if (!alive() || handedOff || !snapshot?.started || !ownsSeat()) return;
        handedOff = true;
        stopPoll();
        stopFeedback();
        try { onJoined({...seat, room: snapshot}); }
        catch {
            handedOff = false;
            snapshot = null;
            if (!alive()) return;
            applyAccess();
            showEntry();
            say('Unable to open the game. Reconnect to the saved seat.');
        }
    }

    function receive(next, initial = false) {
        if (!alive() || !ownsSeat()) return;
        validateRoom(next, seat);
        if (lastRoom && !isNewerRoomSnapshot(next, lastRoom.roomVersion, lastRoom.game?.version ?? 0)) {
            const equal = next.roomVersion === lastRoom.roomVersion
                && (next.game?.version ?? 0) === (lastRoom.game?.version ?? 0);
            if (!equal) {
                if (initial) throw new Error('The server returned an older room state. Reconnect again.');
                return;
            }
            if (!initial && snapshot) return;
        }
        snapshot = lastRoom = next;
        if (snapshot.started) handoff();
        else showRoom();
        if (next.notice) say(next.notice);
    }

    function beginPoll() {
        stopPoll();
        if (!alive() || handedOff || !snapshot || !seat) return;
        const controller = new AbortController();
        poll = controller;
        const identity = seat;
        void api.pollRoom(seat.code, seat.token, snapshot.roomVersion, snapshot.game?.version ?? 0,
            next => {
                if (alive() && poll === controller && seat === identity) {
                    try { receive(next); }
                    catch (error) { say(errorText(error)); return false; } // Keep the last valid room.
                }
            }, controller.signal, connected => {
                if (!alive() || poll !== controller || seat !== identity) return;
                online = connected;
                say(connected ? 'Connection restored.' : 'Connection interrupted. Retrying…');
                showRoom();
            }).catch(error => {
                if (!alive() || poll !== controller || controller.signal.aborted) return;
                stopPoll();
                snapshot = null;
                showEntry();
                say(errorText(error) + ' Reconnect to continue.');
            });
    }

    function acceptReceipt(receipt) {
        if (!alive()) return;
        if (!validSeat(receipt) || !validProfile(profileSession)
                || receipt.profileId !== profileSession.profile.profileId || receipt.token === profileSession.token) {
            throw new Error('The server returned an invalid seat.');
        }
        validateRoom(receipt.room, receipt);
        seat = {code: receipt.code, token: receipt.token, color: receipt.color, profileId: receipt.profileId};
        lastRoom = null;
        online = true;
        const saved = persistSeat(seat);
        receive(receipt.room, true);
        if (!saved) say('Seat storage is unavailable. Refreshing may lose your seat.');
        beginPoll();
    }

    async function run(task) {
        if (busy || !alive() || handedOff) return;
        busy = true;
        const scope = sessionRequests;
        const previousSeat = seat;
        const focused = doc.activeElement;
        const focusedAction = focused && roomView.contains(focused) ? focused.dataset.action : null;
        const entryButtons = new Map();
        if (snapshot) showRoom();
        else for (const node of content.querySelectorAll('button')) {
            entryButtons.set(node, node.disabled);
            node.disabled = true;
        }
        say('');
        try { await task(); }
        catch (error) {
            if (!alive() || scope !== sessionRequests) return;
            if (error?.status === 409 && error.snapshot && seat && snapshot && error.snapshot.code === seat.code) {
                try { receive(error.snapshot); } catch { /* retain last valid state */ }
            }
            say(errorText(error));
        } finally {
            if (scope !== sessionRequests) return; // A newer profile owns the UI.
            busy = false;
            if (!alive() || handedOff) return;
            if (snapshot) {
                showRoom();
                // Busy rendering temporarily disables controls. Restore keyboard focus only
                // when the user has not deliberately focused another part of the screen.
                const now = doc.activeElement;
                if (focusedAction && (!now || now === doc.body || now === focused || !now.isConnected)) {
                    const next = [...roomView.querySelectorAll('[data-action]')]
                        .find(node => node.dataset.action === focusedAction);
                    if (next && !next.disabled) next.focus();
                }
            } else if (previousSeat === seat && entryButtons.size
                    && [...entryButtons.keys()].every(node => content.contains(node))) {
                for (const [node, disabled] of entryButtons) node.disabled = disabled;
            } else showEntry();
        }
    }
    function roomAction(action, body = {}) {
        if (!seat || !snapshot || snapshot.started || handedOff
                || (action !== 'leave' && (!online || !snapshot.connected.includes(seat.color)))
                || (action === 'lobby' && !canEditLobby(snapshot, seat.color))) return;
        return run(async () => {
            const scope = sessionRequests;
            if (action === 'leave') stopPoll();
            let next;
            try {
                next = await request('/api/rooms/' + seat.code + '/' + action, 'POST', body, seat.token);
            } catch (error) {
                if (action === 'leave' && alive() && scope === sessionRequests && snapshot) beginPoll();
                throw error;
            }
            if (!alive() || handedOff) return;
            if (action === 'leave') {
                stopPoll();
                clearSeat();
                seat = snapshot = lastRoom = null;
                stopFeedback();
                applyAccess();
                showEntry();
                say('You left the room.');
            } else {
                receive(next);
                if (!poll) beginPoll();
            }
        });
    }
    async function reconnect() {
        if (!ownsSeat() || (snapshot && online && snapshot.connected.includes(seat.color))) return;
        await run(async () => {
            const scope = sessionRequests;
            try {
                const next = await request('/api/rooms/' + seat.code + '/reconnect', 'POST', {}, seat.token);
                if (!alive()) return;
                online = true;
                receive(next, true);
                beginPoll();
            } catch (error) {
                // Only authoritative rejection invalidates a saved credential.
                if (scope === sessionRequests && [401, 403, 404].includes(error?.status)) {
                    clearSeat();
                    seat = lastRoom = snapshot = null;
                }
                throw error;
            }
        });
    }
    async function discardSeat() {
        if (!seat || snapshot) return;
        await run(async () => {
            const discard = seat;
            const scope = sessionRequests;
            let notice = 'Saved seat discarded.';
            if (ownsSeat()) {
                try { await request('/api/rooms/' + discard.code + '/leave', 'POST', {}, discard.token); }
                catch { notice = 'Saved seat discarded locally. The server could not confirm leaving.'; }
            }
            if (!alive() || scope !== sessionRequests || seat !== discard) return;
            stopPoll();
            clearSeat();
            seat = snapshot = lastRoom = null;
            showEntry();
            say(notice);
        });
    }
    frame.addEventListener('click', event => {
        const action = event.target.closest?.('button[data-action]')?.dataset.action;
        if (!action || event.target.disabled || busy || !alive() || handedOff) return;
        if (action === 'profile') options.onProfileRequired?.();
        else if (action === 'reconnect') void reconnect();
        else if (action === 'discard-seat') void discardSeat();
        else if (action === 'copy' && snapshot) {
            const link = shareLink(snapshot.code);
            if (globalThis.navigator?.clipboard?.writeText) {
                const scope = sessionRequests, owner = seat;
                const report = text => {
                    if (scope === sessionRequests && owner === seat) say(text);
                };
                void globalThis.navigator.clipboard.writeText(link).then(() => report('Invite link copied.'),
                    () => report('Select and copy the invite link above.'));
            } else say('Select and copy the invite link above.');
        } else if (action === 'ready' && snapshot) {
            void roomAction('ready', {ready: !snapshot.ready.includes(seat.color)});
        } else if (action === 'start' && snapshot?.owner === seat?.color && readyToStart(snapshot)) {
            void roomAction('start');
        } else if (action === 'leave' && snapshot) void roomAction('leave');
    });

    showEntry();
    return {
        setProfileSession(value) {
            if (!alive() || handedOff) return false;
            if (value !== null && !validProfile(value)) throw new TypeError('A valid profile receipt is required.');
            const changed = value?.profile?.profileId !== profileSession?.profile?.profileId
                || value?.token !== profileSession?.token;
            if (changed) {
                stopPoll();
                stopFeedback();
                message.textContent = '';
                roomStatus.textContent = '';
                sessionRequests.abort();
                sessionRequests = new AbortController();
                busy = false;
            } else if (busy) return false;
            profileSession = value;
            if (changed) {
                access = loadAccessProfile(value?.profile?.profileId ?? null);
                applyAccess();
            }
            if (seat && !ownsSeat()) {
                stopPoll();
                clearSeat();
                seat = snapshot = lastRoom = null;
            }
            if (snapshot) {
                showRoom();
                if (changed) beginPoll();
            } else showEntry();
            return true;
        },
        setAccessProfile(value) {
            if (!alive() || handedOff) return;
            access = value;
            applyAccess();
        },
        reconnect,
        // The same entry point can later receive a tournament join receipt.
        acceptReceipt(value) {
            if (seat || busy || !alive()) return false;
            acceptReceipt(value);
            return true;
        },
        destroy() {
            lifecycle.abort();
            sessionRequests.abort();
            stopPoll();
            if (!handedOff) stopFeedback();
            if (root.contains(frame)) {
                for (const selector of ['[data-access-live]', '[data-access-availability]', '[data-access-key-hints]'])
                    root.querySelector(selector)?.remove();
            }
            frame.remove();
        }
    };
}
