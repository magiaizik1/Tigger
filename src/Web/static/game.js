import {avatarImage} from './avatar.js';
// Authoritative browser game and application navigation. No game rules are duplicated here.
import * as apiDefault from './api.js';
import {mountLobby} from './lobby.js';
import {loadAccessProfile, saveAccessProfile, applyAccessProfile, mountAccessibility,
    onAccessibleSnapshot, stopAccessibleFeedback} from './accessibility.js';

const archiveKey='tigger.otherSessions.v1';
const SEAT_KEY = 'tigger.roomSeat.v1';
const PROFILE_KEY = 'tigger.profileSession.v1';
const terminal = snapshot => snapshot.abandoned || snapshot.phase === 'GAME_FINISHED';
let activeGame;
const validVersion = value => Number.isSafeInteger(value) && value >= 0;
const strings = list => Array.isArray(list) && list.every(item => typeof item === 'string');
const record = value => value != null && typeof value === 'object' && !Array.isArray(value);
const objects = list => Array.isArray(list) && list.every(record);
const nonempty = value => typeof value === 'string' && value.trim().length > 0;
const colorValue = value => ['RED','BLUE','GREEN','YELLOW'].includes(value);
const difficultyValue = value => ['EASY','MEDIUM','HARD'].includes(value);
const tokenState = value => ['CASTLE','COMMON_PATH','HOME_PATH','FINISHED'].includes(value);
const onPath = value => ['COMMON_PATH','HOME_PATH'].includes(value);
const unit = value => Number.isFinite(value) && value >= 0 && value <= 1;
const index = value => Number.isSafeInteger(value) && value >= 0;
const answerIndex = value => index(value) && value < 4;
const position = value => record(value) && nonempty(value.pathId) && index(value.squareIndex);
const validAnswer = value => record(value) && index(value.questionId) && value.questionId > 0
    && answerIndex(value.selectedIndex) && answerIndex(value.correctIndex)
    && value.correct === (value.selectedIndex === value.correctIndex) && Number.isSafeInteger(value.movementDelta);
const validCell = value => record(value) && nonempty(value.pathId) && index(value.index)
    && ['NORMAL','START','SAFE','ARROW','QUESTION','SURPRISE','HOME'].includes(value.type)
    && (value.owner == null || colorValue(value.owner))
    && (value.type === 'QUESTION' ? difficultyValue(value.questionDifficulty) : value.questionDifficulty == null)
    && [value.x,value.y,value.w,value.h].every(unit) && value.w > 0 && value.h > 0
    && value.x + value.w <= 1.000000001 && value.y + value.h <= 1.000000001;
const validToken = value => record(value) && index(value.tokenId) && colorValue(value.owner)
    && tokenState(value.state) && unit(value.x) && unit(value.y)
    && (onPath(value.state) ? nonempty(value.pathId) && index(value.index) : value.pathId == null && value.index == null);
const validMove = value => record(value) && index(value.tokenId) && tokenState(value.destinationState)
    && Array.isArray(value.path) && value.path.every(position)
    && (onPath(value.destinationState) ? position(value.destination) : value.destination == null);
const validQuestion = value => record(value) && index(value.id) && value.id > 0 && nonempty(value.topic)
    && difficultyValue(value.difficulty) && nonempty(value.text) && strings(value.options)
    && value.options.length === 4 && value.options.every(nonempty);
const validPending = value => record(value) && nonempty(value.eventId) && colorValue(value.actor)
    && typeof value.requiresAck === 'boolean'
    && (value.type == null ? value.requiresAck : ['QUESTION','OPPONENT_SELECTION','OPPONENT_ROLL','OPPONENT_TOKEN_SELECTION','SPECIAL_TURN'].includes(value.type))
    && (value.question == null ? value.type !== 'QUESTION' || value.requiresAck : value.type === 'QUESTION' && validQuestion(value.question))
    && Array.isArray(value.opponents) && value.opponents.every(colorValue)
    && Array.isArray(value.eligibleTokenIds) && value.eligibleTokenIds.every(index);
const validEvents = values => objects(values) && values.every(value => nonempty(value.eventId)
    && ['TURN_CHANGED','DICE','MOVE','CAPTURE','QUESTION_SHOWN','ANSWERED','SURPRISE','FINISH_TOKEN','GAME_FINISHED','PAUSED','RESUMED','ABANDONED','NOTICE'].includes(value.kind)
    && (value.actor == null || colorValue(value.actor)) && (value.tokenId == null || index(value.tokenId))
    && (value.questionId == null || index(value.questionId) && value.questionId > 0)
    && typeof value.message === 'string' && (value.kind === 'ANSWERED' ? validAnswer(value.answer)
        && (value.questionId == null || value.questionId === value.answer.questionId) : value.answer == null));
const validRoll = value => record(value) && index(value.regular) && value.regular >= 1 && value.regular <= 6
    && ['NORMAL','SPECIAL'].includes(value.kind) && index(value.commonSteps) && index(value.homeSteps)
    && (value.multiplier == null ? value.kind !== 'SPECIAL' : index(value.multiplier) && value.multiplier >= 1 && value.multiplier <= 6);
function validPresentation(value) {
    const last = value.lastRoll, status = value.saveStatus;
    if (last != null && (!record(last) || !nonempty(last.eventId) || !validVersion(last.version)
            || last.version === 0 || last.version > value.version || !colorValue(last.actor)
            || !value.players.some(player => player.color === last.actor)
            || !['ROLL','SPECIAL_ROLL','OPPONENT_ROLL'].includes(last.commandType)
            || !difficultyValue(last.diceDifficulty) || !validRoll(last.roll)
            || (last.commandType === 'OPPONENT_ROLL' ? last.diceDifficulty !== 'EASY' : last.diceDifficulty !== value.difficulty)
            || (last.commandType === 'SPECIAL_ROLL' ? last.roll.kind !== 'SPECIAL' : last.roll.kind !== 'NORMAL'))) return false;
    return status == null || record(status) && status.gameId === value.gameId
        && status.version === value.version && ['PENDING','ERROR','SUCCESS'].includes(status.state);
}
function validGame(value) {
    return record(value) && nonempty(value.gameId) && validVersion(value.version)
        && difficultyValue(value.difficulty)
        && ['WAITING_FOR_ROLL','WAITING_FOR_SELECTION','RESOLVING','WAITING_FOR_EVENT','GAME_FINISHED'].includes(value.phase)
        && (value.activePlayer == null || colorValue(value.activePlayer))
        && objects(value.players) && value.players.every(p => nonempty(p.name) && colorValue(p.color)
            && ['HUMAN','BOT'].includes(p.kind))
        && objects(value.cells) && value.cells.every(validCell) && objects(value.tokens) && value.tokens.every(validToken)
        && objects(value.legalMoves) && value.legalMoves.every(validMove)
        && strings(value.allowedCommands) && value.allowedCommands.every(c=>['ROLL','SPECIAL_ROLL','SELECT_TOKEN','ANSWER','SELECT_OPPONENT','OPPONENT_ROLL','SELECT_OPPONENT_TOKEN','ACK','PAUSE','RESUME','ABANDON'].includes(c))
        && Array.isArray(value.ranking) && value.ranking.every(colorValue)
        && typeof value.paused === 'boolean' && typeof value.abandoned === 'boolean' && validVersion(value.elapsedMillis)
        && (value.lastAnswer == null ? value.lastAnswerEventId == null : nonempty(value.lastAnswerEventId) && validAnswer(value.lastAnswer))
        && (value.roll == null || validRoll(value.roll)) && (value.pending == null || validPending(value.pending))
        && validPresentation(value);
}
function validRoom(value, code) {
    return record(value) && value.code === code && validVersion(value.roomVersion) && value.started === true
        && validGame(value.game) && Array.isArray(value.pauseVotes) && value.pauseVotes.every(colorValue) && validEvents(value.recentEvents);
}

function element(doc, tag, text, className) {
    const node = doc.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (className) node.className = className;
    return node;
}
function button(doc, title, action, disabled = false, key = title) {
    const node = element(doc, 'button', title);
    node.type = 'button'; if (!disabled) node.dataset.focusKey = key; node.disabled = disabled;
    if (['ROLL', 'SPECIAL_ROLL', 'OPPONENT_ROLL', 'ACK'].includes(key)) node.className = 'game-primary-action';
    node.addEventListener('click', event => { if (!node.disabled && node.isConnected) return action(event); }); return node;
}
function uuid() {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64; bytes[8] = (bytes[8] & 63) | 128;
    const hex = Array.from(bytes, n => n.toString(16).padStart(2, '0')).join('');
    return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join('-');
}
function storageGet(key) { try { return JSON.parse(sessionStorage.getItem(key)); } catch { return null; } }
function storageSet(key, value) {
    try {
        const encoded=JSON.stringify(value);
        sessionStorage.setItem(key,encoded);
        return sessionStorage.getItem(key)===encoded;
    } catch { return false; }
}

// Keep the archived copy authoritative until both active records are durable.
export function restoreProfileSession(receipt, others) {
    const id=receipt.profile.profileId;
    const backupKey=SEAT_KEY+'.'+id;
    const seat=others.get(id)?.seat??storageGet(backupKey);
    if(seat && seat.profileId!==id)return false;
    if(!storageSet(PROFILE_KEY,receipt) || (seat && !storageSet(SEAT_KEY,seat)))return false;
    if(others.has(id)){
        const remaining=new Map(others);
        remaining.delete(id);
        if(!storageSet(archiveKey,[...remaining.values()]))return false;
        others.delete(id);
    }
    if(seat)storageRemove(backupKey);
    return true;
}
function storageRemove(key) { try { sessionStorage.removeItem(key); } catch { /* Storage unavailable. */ } }

export function dispatchCommand(type, value = null, targetColor = null) {
    if (!activeGame) return Promise.reject(new Error('No active game.'));
    return activeGame.dispatch(type, value, targetColor);
}
export function renderGame(root, roomSnapshot, events = []) {
    if (activeGame?.root !== root) return false;
    return activeGame.acceptRoom(roomSnapshot, events);
}

export function mountGame(root, roomReceipt, api, accessProfile, options = {}) {
    if (!roomReceipt || !validRoom(roomReceipt.room, roomReceipt.code) || !roomReceipt.token || !roomReceipt.color) throw new TypeError('A started room receipt is required.');
    activeGame?.destroy();
    const doc = root.ownerDocument;
    const life = new AbortController();
    let room = roomReceipt.room, game = room.game, profile = accessProfile;
    let waiting = false, connected = true, modules = null, moduleError = false;
    let inFlight = null, consistencyBlocked = false;
    // Retain the last durable confirmation even after advancing to an unsaved turn.
    let confirmedThrough = confirmed(game) ? game.version : -1;
    let confirmedDice = confirmed(game) ? rollEvidence(game) : null;
    let questionPanelId = null;
    let tutorLife, reportRequest, reportVersion;
    let celebrated = false;
    let feedbackEventId = null;
    let activeQuestionOccurrence = null;
    let activeQuestionId = null;
    let activeQuestionActor = null;
    let activeQuestionDto = null;
    let previousAnswerEvent = null;
    let lastBoardVersion = -1, lastBoardPermission = '', lastDiceKey = null;
    let replay = null;
    const now = options.now ?? (() => performance.now());
    const schedule = options.setInterval ?? globalThis.setInterval;
    const unschedule = options.clearInterval ?? globalThis.clearInterval;
    let clockBase = game.elapsedMillis, clockAt = now(), clockRunning = !game.paused && !terminal(game);
    const elapsed = () => clockBase + (clockRunning ? Math.max(0,now()-clockAt) : 0);
    function anchorClock(snapshot, running) {
        clockBase = snapshot.elapsedMillis; clockAt = now(); clockRunning = running;
    }
    function stopClock() { clockBase = elapsed(); clockAt = now(); clockRunning = false; }
    function clockText() {
        const seconds = Math.floor(elapsed()/1000);
        return Math.floor(seconds/60)+':'+String(seconds%60).padStart(2,'0');
    }
    let pendingFocusKey = null;
    const code = roomReceipt.code, token = roomReceipt.token, color = roomReceipt.color;
    const seatProfile = roomReceipt.profileId ?? game.players.find(p=>p.color===color)?.profileId;
    const base = '/api/rooms/' + code;
    const frame = element(doc, 'section', undefined, 'game-screen');
    const header = element(doc, 'header', undefined, 'game-header');
    const heading = element(doc, 'h2', 'Room ' + code);
    const state = element(doc, 'p', '', 'game-status'); state.setAttribute('role', 'status');
    const timer = element(doc, 'span', '', 'game-timer');
    const feedback = element(doc, 'p', '', 'game-notice'); feedback.setAttribute('aria-live', 'polite');
    const setup = element(doc, 'div', undefined, 'game-toolbar');
    const reconnect = button(doc, 'Reconnect', () => roomAction('reconnect'), false, 'reconnect');
    const save = button(doc, 'Save game', () => roomAction('save'), false, 'save');
    const pause = button(doc, 'Pause', () => roomAction('pause', {pause:!game.paused && !room.pauseVotes?.includes(color)}), false, 'pause');
    const leave = button(doc, 'Leave game', async () => {
        if (!mayLeave()) { say(saveMessage(game)); return; }
        if (!terminal(game) && !globalThis.confirm('Leave this game? You can reconnect to your saved seat.')) return;
        await roomAction('leave', {}, true);
    }, false, 'leave');
    setup.append(save, pause, reconnect, leave);
    header.append(heading, state, timer, setup, feedback);
    const body = element(doc, 'div', undefined, 'game-layout');
    const boardWrap = element(doc, 'div', undefined, 'board-scroll');
    boardWrap.setAttribute('aria-label', 'Game board'); boardWrap.dataset.accessBoardScroll = ''; boardWrap.tabIndex = 0;
    let board = element(doc, 'div', undefined, 'tigger-board'); board.dataset.accessBoard = ''; boardWrap.append(board);
    const sidebar = element(doc, 'aside', undefined, 'game-sidebar');
    let dice = element(doc, 'div', undefined, 'dice-panel');
    let actions = element(doc, 'div', undefined, 'game-actions');
    let learning = element(doc, 'div', undefined, 'game-learning');
    const report = element(doc, 'div', undefined, 'game-report');
    sidebar.append(dice, actions, learning, report);
    body.append(boardWrap, sidebar);
    const replayHost = element(doc,'section',undefined,'game-replay');
    replayHost.hidden = true;
    replayHost.setAttribute('aria-label','Read-only replay');
    frame.append(header, body, replayHost); root.replaceChildren(frame);
    const ticker = schedule(() => { if (!life.signal.aborted && !replay && timer.textContent !== clockText()) timer.textContent = clockText(); }, 250);
    accessible(() => applyAccessProfile(root, profile, game.gameId));

    const alive = () => !life.signal.aborted;
    function say(message) { if (alive()) feedback.textContent = message; }
    function mayLeave() {
        return !terminal(game) || game.abandoned || confirmed(game);
    }
    function mayReport() {
        // Abandonment permits departure, not access to unconfirmed learning data.
        return alive() && connected && !consistencyBlocked && !replay && terminal(game) && confirmed(game) && nonempty(seatProfile)
            && game.players.some(p=>p.color===color && p.profileId===seatProfile && p.kind==='HUMAN');
    }
    function seatConnected() {
        return connected && !consistencyBlocked && (room.connected == null || Array.isArray(room.connected) && room.connected.includes(color));
    }
    function announceSnapshot(events = [], announcement) {
        if (!replay) accessible(() => onAccessibleSnapshot(game, events, {announcement, online: {
            seatColor:color, profileId:seatProfile, connected:seatConnected(), canCommand:can
        }}));
    }
    function can(type) { return !waiting && permitted(type); }
    function permitted(type) {
        const actor = game.pending?.actor ?? game.activePlayer;
        return alive() && seatConnected() && !replay && !terminal(game) && !game.paused
            && actor === color && ownsSeat(game) && game.allowedCommands.includes(type);
    }
    // Speech, audio and live-region failures must not reject a valid snapshot.
    function accessible(action) {
        try { action(); } catch { /* Accessibility devices are optional. */ }
    }
    function ownsSeat(snapshot) {
        return nonempty(seatProfile) && snapshot.players.some(p =>
            p.color === color && p.profileId === seatProfile && p.kind === 'HUMAN');
    }
    // Keep a copy of the last roll (or explicit absence of a roll) at the
    // confirmed checkpoint. Legacy DTOs without lastRoll have no dice evidence.
    function rollEvidence(snapshot) {
        if (!Object.hasOwn(snapshot,'lastRoll')) return null;
        const last = snapshot.lastRoll;
        return {through:snapshot.version, last:last == null ? null : {...last,roll:{...last.roll}}};
    }
    function contradictsConfirmedRoll(snapshot, evidence = confirmedDice) {
        if (!evidence) return false;
        const expected = evidence.last, actual = snapshot.lastRoll;
        if (!actual) return expected != null;
        // A genuinely subsequent roll may supersede the confirmed roll, but
        // it cannot reuse the immutable event identity at a different version.
        if (actual.version > evidence.through) return actual.eventId === expected?.eventId;
        // At or before the checkpoint the last roll must be exactly the
        // confirmed one; an older, invented, or changed roll is a contradiction.
        return !expected || ['eventId','version','actor','commandType','diceDifficulty']
            .some(key => actual[key] !== expected[key])
            || ['regular','multiplier','kind','commonSteps','homeSteps']
                .some(key => actual.roll[key] !== expected.roll[key]);
    }
    function olderRoll(next) {
        return !!game.lastRoll && (!next.lastRoll || next.lastRoll.version < game.lastRoll.version
            || next.lastRoll.version === game.lastRoll.version && next.lastRoll.eventId !== game.lastRoll.eventId);
    }
    function acceptGame(next, events = [], recovery = false, nextRoom = null) {
        if (!validGame(next) || !validEvents(events) || next.gameId !== game.gameId
                || (!recovery && (consistencyBlocked || next.version < game.version))) return false;
        const rollback = recovery && next.version < game.version;
        // Dice evidence can rewind even when a recovered game has already
        // reached the same or a higher version. Only authenticated recovery
        // may replace it; ordinary polls and command replies stay monotonic.
        if (contradictsConfirmedRoll(next) || (!recovery && olderRoll(next))) return false;
        const previous = {game, room, clockBase, clockAt, clockRunning};
        // Only an ordered room snapshot (or an authenticated reconnect) can
        // replace same-game-version save evidence. Command responses do not carry
        // a room cursor, and conflicting duplicates cannot supersede that evidence.
        const newerReceipt = recovery || nextRoom && (nextRoom.roomVersion > room.roomVersion
            || nextRoom.game.version > room.game.version);
        if (next.version === game.version && !newerReceipt)
            next = {...next,saveStatus:game.saveStatus};
        const revokedReplay = replay && (recovery || !confirmed(next) || next.version !== replay.version
            || !terminal(next) || next.abandoned) ? replay : null;
        if (revokedReplay) replay = null;
        game = next; room = nextRoom ?? room;
        if (recovery || next.version !== previous.game.version || next.elapsedMillis !== previous.game.elapsedMillis
                || next.paused !== previous.game.paused || terminal(next) !== terminal(previous.game))
            anchorClock(next,connected && !next.paused && !terminal(next));
        try { draw(recovery); }
        catch {
            game = previous.game; room = previous.room;
            if (revokedReplay) replay = revokedReplay;
            ({clockBase,clockAt,clockRunning}=previous);
            // All fallible module rendering takes place off-screen. The visible
            // controls, question tracking, focus and Tutor session remain intact.
            return false;
        }
        if (confirmed(next) && next.version >= confirmedThrough) {
            confirmedThrough = next.version;
            // A missing legacy field must not erase previously confirmed evidence.
            confirmedDice = rollEvidence(next) ?? confirmedDice;
        }
        if (rollback) celebrated = false;
        if (recovery) closeTutor();
        if (reportVersion != null && (reportVersion !== game.version || !mayReport() || recovery)) cancelReport();
        if (revokedReplay) {
            clearReplayView(revokedReplay);
            say(saveMessage(game));
        } else if (feedback.textContent === saveMessage(previous.game)
                && saveMessage(previous.game) !== saveMessage(game)) {
            say(saveMessage(game));
        }
        if (!recovery && !replay) {
            if (inFlight && !nextRoom) inFlight.events = events;
            else announceSnapshot(events);
        }
        return true;
    }
    function acceptRoom(next, events = next?.recentEvents ?? [], recovery = false, request = null) {
        // Only the private authenticated reconnect path can reset either cursor.
        // Ordinary polls and command responses must always remain monotonic.
        if (!validRoom(next, code) || !validEvents(events)
                || (!recovery && next.roomVersion < room.roomVersion) || next.game.gameId !== game.gameId) return false;
        if (recovery && (!ownsSeat(next.game)
                || (next.players != null && (!Array.isArray(next.players) || !next.players.some(p =>
                    p?.color === color && p.profileId === seatProfile && p.kind === 'HUMAN')))
                || (next.connected != null && (!Array.isArray(next.connected) || !next.connected.includes(color))))) return false;
        // A successfully accepted poll may advance while reconnect is in
        // flight. Never apply an older response over that newer receipt, or
        // mistake a confirmation received after dispatch for lost storage.
        // Confirmations known before dispatch still protect real rollbacks.
        if (recovery && request && next.game.version >= request.confirmedThrough
                && !contradictsConfirmedRoll(next.game, request.confirmedDice)
                && (room.roomVersion > request.roomVersion || game.version > request.gameVersion)
                && next.roomVersion <= room.roomVersion && next.game.version <= game.version
                && (next.roomVersion < room.roomVersion || next.game.version < game.version)) {
            request.superseded = true;
            return true;
        }
        const lostVersion = recovery && next.game.version < confirmedThrough;
        const lostRoll = recovery && (contradictsConfirmedRoll(next.game)
            || request && contradictsConfirmedRoll(next.game, request.confirmedDice));
        if (lostVersion || lostRoll) {
            consistencyBlocked = true;
            connected = false;
            stopClock();
            cancelReport(); closeTutor();
            if (replay) { const current = replay; replay = null; clearReplayView(current); }
            throw new Error(lostVersion
                ? 'Game consistency error: the server recovered an older version than a confirmed save. Resynchronize to verify the saved game.'
                : 'Game consistency error: the server recovered contradictory confirmed roll evidence. Resynchronize to verify the saved game.');
        }
        return acceptGame(next.game, events, recovery, next);
    }
    function beginRequest(kind) {
        inFlight?.controller.abort();
        const request = {kind, controller: new AbortController(), roomVersion:room.roomVersion,
            gameVersion:game.version, confirmedThrough, confirmedDice};
        inFlight = request;
        waiting = true;
        return request;
    }
    function currentRequest(request) {
        return alive() && inFlight === request && !request.controller.signal.aborted;
    }
    async function roomAction(action, data = {}, close = false) {
        if (!alive() || (waiting && !(action === 'reconnect' && inFlight?.kind === 'command'))
                || (close && !mayLeave()) || (consistencyBlocked && action !== 'reconnect')
                || (!connected && !close && action !== 'reconnect')) return;
        const request = beginRequest(action);
        try {
            draw();
            announceSnapshot();
            const response = await api.request(base + '/' + action, 'POST', data, token, {signal:request.controller.signal});
            if (!currentRequest(request)) return;
            if (close) {
                if (!mayLeave()) { say(saveMessage(game)); return; }
                if (terminal(game)) {
                    const stored = storageGet(SEAT_KEY);
                    if (!stored || (stored.code === code && stored.token === token)) storageRemove(SEAT_KEY);
                }
                destroy(); options.onLeave?.(); return;
            }
            if (action === 'reconnect') {
                // Keep the existing poll alive until a fresh authenticated snapshot
                // has been accepted. startPoll replaces it only after recovery succeeds.
                const restored = validGame(response?.game)
                    && (response.game.version < game.version || olderRoll(response.game));
                if (!acceptRoom(response, response?.recentEvents, true, request)) throw new Error('Invalid reconnection response.');
                if (request.superseded) {
                    if (seatConnected()) say('Current game state is up to date.');
                    return;
                }
                const announcement = restored ? 'The server restored an earlier saved state. Unsaved actions may have been lost.' : 'Reconnected.';
                consistencyBlocked = false;
                connected = true; anchorClock(game,!game.paused && !terminal(game)); startPoll(); say(announcement);
                accessible(() => stopAccessibleFeedback());
                accessible(() => applyAccessProfile(root, profile, game.gameId));
                request.events = room.recentEvents;
                request.announcement = announcement;
            } else {
                if (!response || !acceptRoom(response)) throw new Error('Invalid or stale room response.');
                if (action === 'save') say(saveMessage(game));
            }
        } catch(error) {
            if (currentRequest(request)) {
                say(error.message || 'Request failed.');
                if (consistencyBlocked) request.announcement = error.message;
            }
        }
        finally { finishRequest(request); }
    }
    async function dispatch(type, value = null, targetColor = null) {
        if (!can(type)) return false;
        const request = beginRequest('command');
        const answerOccurrence = type === 'ANSWER' ? game.pending?.eventId : null;
        try {
            draw();
            announceSnapshot();
            const result = await api.request(base + '/commands','POST',{
                commandId:uuid(), expectedVersion:game.version, actor:color, type, value, targetColor
            },token,{signal:request.controller.signal});
            if (!currentRequest(request)) return false;
            if (result?.snapshot) acceptGame(result.snapshot,result.events);
            return result?.accepted === true;
        } catch(error) {
            if (currentRequest(request)) {
                if (error.snapshot) acceptGame(error.snapshot);
                if (type !== 'ANSWER' || (permitted('ANSWER') && game.pending?.eventId === answerOccurrence))
                    say(error.message || 'Action failed.');
            }
            return false;
        } finally { finishRequest(request); }
    }
    function finishRequest(request) {
        if (inFlight !== request) return;
        inFlight = null;
        waiting = false;
        if (!alive()) return;
        try { draw(); }
        catch {
            // Even a failed redraw must leave the recovery/exit controls usable.
            reconnect.disabled = false; leave.disabled = consistencyBlocked || !mayLeave();
            say('Unable to refresh the screen. Resynchronize to retry.');
        }
        announceSnapshot(request.events, request.announcement);
    }
    function draw(recovery = false) {
        if (!alive()) return;
        const focus = doc.activeElement;
        const key = frame.contains(focus) ? focus?.dataset.focusKey : null;
        let nextFocusKey = pendingFocusKey;
        if (key) nextFocusKey = key;
        else if (focus?.isConnected && focus !== doc.body) nextFocusKey = null;
        const actorColor = game.pending?.actor ?? game.activePlayer;
        const player = game.players.find(p => p.color === actorColor);
        const clock = clockText();
        const statusText = terminal(game) ? (game.abandoned ? 'Game abandoned.' : 'Game finished.')
            : (game.paused ? 'Paused · ' : '') + (player ? player.name + ' (' + player.color + ') · ' : '')
              + game.difficulty;
        const nextActions = element(doc, 'div', undefined, 'game-actions');
        const victory = !game.abandoned && game.phase === 'GAME_FINISHED' && game.players.length >= 2
            && game.ranking.length === game.players.length && new Set(game.ranking).size === game.ranking.length
            && game.ranking.every(rank => game.players.some(p => p.color === rank));
        if (terminal(game)) {
            if (victory) {
                const podium = element(doc,'div',undefined,'victory-podium');
                podium.setAttribute('role','group');
                podium.setAttribute('aria-label','Victory podium');
                podium.dataset.celebrate = String(!!modules && !celebrated && !profile.reducedMotion && !recovery);
                for (const [index,rank] of game.ranking.slice(0,3).entries()) {
                    const player = game.players.find(p=>p.color===rank);
                    const step = element(doc,'div',undefined,'victory-step');
                    step.append(avatarImage(doc,player.avatarId,56),element(doc,'strong','Place '+(index+1)),
                        element(doc,'span',(index===0?'Winner: ':'')+player.name+' ('+rank+')'));
                    podium.append(step);
                }
                nextActions.append(element(doc,'h3','Congratulations!','victory-heading'),podium);
            }
            const ranking = element(doc,'ol');
            for (const rank of game.ranking) {
                const winner=game.players.find(p=>p.color===rank);
                ranking.append(element(doc,'li',winner ? winner.name+' ('+rank+')' : rank));
            }
            nextActions.append(element(doc,'h3','Final ranking'),ranking,
                button(doc,'View learning report',showReport,waiting || !modules || !mayReport(),'report'));
            if (!game.abandoned) {
                nextActions.append(element(doc,'p',saveMessage(game),'game-save-status'),
                    button(doc,'Replay',openReplay,!connected || waiting || !confirmed(game) || !modules,'replay'));
            }
        } else if (game.paused) {
            nextActions.append(element(doc,'p','Waiting for the players to resume.'));
        } else if (actorColor !== color || !ownsSeat(game)) {
            nextActions.append(element(doc,'p','Waiting for '+(player?.name??'the active player')+'.'));
        } else {
            for (const [type,label] of [['ROLL','Roll the dice'],['SPECIAL_ROLL','Roll the special dice'],
                ['OPPONENT_ROLL','Roll for opponent'],['ACK','Continue']]) {
                if (game.allowedCommands.includes(type)) nextActions.append(button(doc,label,()=>dispatch(type),!can(type),type));
            }
            if (game.allowedCommands.includes('SELECT_TOKEN')) {
                if (can('SELECT_TOKEN')) nextActions.append(element(doc,'p','Choose a highlighted token or its numbered button.'));
                for (const move of game.legalMoves) nextActions.append(button(doc,'Token '+move.tokenId,
                    ()=>dispatch('SELECT_TOKEN',move.tokenId),!can('SELECT_TOKEN'),'token-'+move.tokenId));
            }
            if (game.allowedCommands.includes('SELECT_OPPONENT')) {
                for (const opponent of game.pending?.opponents??[]) nextActions.append(button(doc,'Choose '+opponent,
                    ()=>dispatch('SELECT_OPPONENT',null,opponent),!can('SELECT_OPPONENT'),'opponent-'+opponent));
            }
            if (game.allowedCommands.includes('SELECT_OPPONENT_TOKEN')) {
                for (const id of game.pending?.eligibleTokenIds??[]) nextActions.append(button(doc,'Opponent token '+id,
                    ()=>dispatch('SELECT_OPPONENT_TOKEN',id),!can('SELECT_OPPONENT_TOKEN'),'opponent-token-'+id));
            }
        }
        let nextBoard, nextDice;
        const permission = [can('SELECT_TOKEN'),can('SELECT_OPPONENT_TOKEN')].join(':');
        const presentation = game.lastRoll;
        // Legacy snapshots may display a legal roll, but only a new authoritative
        // event identity can animate a roll after the first paint.
        const displayed = presentation?.roll ?? (Object.hasOwn(game,'lastRoll') ? null : game.roll);
        const diceKey = presentation ? presentation.eventId : displayed ? 'legacy:'+JSON.stringify(displayed) : null;
        let diceChanged = false;
        if (modules && (recovery || lastBoardVersion !== game.version || lastBoardPermission !== permission)) {
            nextBoard = element(doc, 'div', undefined, 'tigger-board'); nextBoard.dataset.accessBoard = '';
            modules.board.renderBoard(nextBoard,game,profile,permission==='false:false' ? undefined : id => {
                if (board !== nextBoard || !nextBoard.isConnected) return;
                if (can('SELECT_TOKEN') && game.legalMoves.some(move=>move.tokenId===id)) dispatch('SELECT_TOKEN',id);
                else if(can('SELECT_OPPONENT_TOKEN') && game.pending?.eligibleTokenIds.includes(id)) dispatch('SELECT_OPPONENT_TOKEN',id);
            });
        }
        if (modules && (lastBoardVersion === -1 || recovery || diceKey !== lastDiceKey || !dice.children.length)) {
            nextDice = element(doc,'div',undefined,'dice-panel');
            const settled = recovery || lastBoardVersion === -1 || game.paused || terminal(game)
                || diceKey === lastDiceKey || !presentation;
            modules.board.renderDice(nextDice,displayed,profile.reducedMotion,
                {gameId:game.gameId,eventId:diceKey,diceDifficulty:presentation?.diceDifficulty,settled});
            if (presentation) nextDice.append(element(doc,'p','Last roll: '+presentation.actor+' · '+presentation.diceDifficulty));
            diceChanged = true;
        }
        const question = modules ? prepareQuestion(recovery) : null;
        // Record reversible DOM edits before applying them. No game tracking
        // variables or Tutor session are changed until the entire update succeeds.
        const undo = [];
        const set = (node, property, value) => {
            const previous = node[property];
            if (previous !== value) {
                undo.push(() => { node[property] = previous; });
                node[property] = value;
            }
        };
        const swap = (parent, next, previous) => {
            undo.push(() => {
                if (next.parentNode === parent) parent.replaceChild(previous, next);
            });
            parent.replaceChild(next, previous);
        };
        try {
            set(state,'textContent',statusText);
            set(timer,'textContent',clock);
            set(save,'disabled',waiting || !connected || !!replay);
            set(leave,'disabled',waiting || consistencyBlocked || !mayLeave());
            set(pause,'disabled',waiting || !connected || terminal(game));
            set(pause,'textContent',room.pauseVotes?.includes(color) ? 'Vote to resume' : game.paused ? 'Ready to resume' : 'Vote to pause');
            set(reconnect,'textContent',connected ? 'Resynchronize' : 'Reconnect');
            set(reconnect,'disabled',waiting && inFlight?.kind !== 'command');
            swap(sidebar,nextActions,actions);
            if (nextBoard) {
                swap(boardWrap,nextBoard,board);
            } else if (!modules && moduleError) set(board,'textContent','Board components could not be loaded.');
            if (nextDice) swap(sidebar,nextDice,dice);
            if (question) {
                if (question.panel) swap(sidebar,question.panel,learning);
                if (game.pending?.question && !question.feedbackId)
                    for (const control of (question.panel ?? learning).querySelectorAll('button,input,select'))
                        set(control,'disabled',!can('ANSWER'));
            }
        } catch(error) {
            for (const revert of undo.reverse()) {
                try { revert(); } catch { /* Best effort if the DOM itself is unavailable. */ }
            }
            if (focus?.isConnected) accessible(() => focus.focus());
            throw error;
        }
        if (victory && modules) celebrated = true;
        actions = nextActions;
        if (nextBoard) { board = nextBoard; lastBoardVersion = game.version; lastBoardPermission = permission; }
        if (diceChanged) { dice = nextDice; lastDiceKey = diceKey; }
        if (question) {
            if (question.panel) learning = question.panel;
            ({occurrence:activeQuestionOccurrence, id:activeQuestionId, actor:activeQuestionActor,
                dto:activeQuestionDto, previousAnswer:previousAnswerEvent,
                feedbackId:feedbackEventId, key:questionPanelId} = question);
            if (question.panel) accessible(() => closeTutor());
        }
        pendingFocusKey = nextFocusKey;
        if (pendingFocusKey && (!focus?.isConnected || focus === doc.body || focus?.disabled)) {
            accessible(() => {
                const target = [...frame.querySelectorAll('[data-focus-key]')].find(node=>node.dataset.focusKey===pendingFocusKey && !node.disabled);
                if (target) { target.focus(); pendingFocusKey = null; }
                else if (key?.startsWith('board-token-')) { boardWrap.focus(); pendingFocusKey=null; }
            });
        }
    }
    function confirmed(snapshot) {
        return snapshot.saveStatus?.state === 'SUCCESS' && snapshot.saveStatus.gameId === snapshot.gameId
            && snapshot.saveStatus.version === snapshot.version;
    }
    function saveMessage(snapshot) {
        if (confirmed(snapshot)) return 'Game saved.';
        if (snapshot.saveStatus?.state === 'ERROR') return 'Save failed. Retry Save game.';
        return 'Save not yet confirmed.';
    }
    function clearReplayView(current) {
        current.controller?.abort();
        replayHost.replaceChildren(); replayHost.hidden=true; body.hidden=false; setup.hidden=false;
    }
    function closeReplay() {
        if (!replay) return;
        const current = replay; replay = null;
        clearReplayView(current);
        draw(); accessible(() => [...frame.querySelectorAll('[data-focus-key]')].find(n=>n.dataset.focusKey==='replay'&&!n.disabled)?.focus());
    }
    function openReplay() {
        if (!alive() || !connected || consistencyBlocked || waiting || !modules || !terminal(game) || game.abandoned || !confirmed(game)) return;
        replay = {gameId:game.gameId,version:game.version,index:0,controller:null,frame:null};
        cancelReport(); closeTutor(); accessible(() => stopAccessibleFeedback());
        body.hidden=true; setup.hidden=true; replayHost.hidden=false;
        void loadReplay(0);
    }
    function drawReplay(message = '') {
        if (!replay) return;
        const focusKey = replayHost.contains(doc.activeElement) ? doc.activeElement?.dataset.focusKey : null;
        const current = replay;
        replayHost.replaceChildren(element(doc,'h3','Read-only replay'));
        const nav = element(doc,'div',undefined,'replay-controls');
        const last = current.version;
        nav.append(button(doc,'First',()=>loadReplay(0),current.index===0,'replay-first'),
            button(doc,'Previous',()=>loadReplay(current.index-1),current.index===0,'replay-previous'),
            button(doc,'Next',()=>loadReplay(current.index+1),current.index===last,'replay-next'),
            button(doc,'Last',()=>loadReplay(last),current.index===last,'replay-last'),
            button(doc,'Back to results',closeReplay,false,'replay-back'));
        replayHost.append(nav,element(doc,'p','Frame '+(current.index+1)+' of '+(last+1)));
        if (message) {
            const notice=element(doc,'p',message);notice.setAttribute('role','status');replayHost.append(notice);
        }
        const target = [...replayHost.querySelectorAll('[data-focus-key]')].find(n=>n.dataset.focusKey===focusKey && !n.disabled);
        if (target) target.focus();
        else if (!replayHost.contains(doc.activeElement)) [...replayHost.querySelectorAll('[data-focus-key]')].find(n=>!n.disabled)?.focus();
        if (!current.frame) return;
        const scroll=element(doc,'div',undefined,'board-scroll');scroll.dataset.accessBoardScroll='';
        const host=element(doc,'div',undefined,'tigger-board');host.dataset.accessBoard='';scroll.append(host);
        modules.board.renderBoard(host,current.frame,profile);
        const roll=current.frame.lastRoll;
        const diceHost=element(doc,'div',undefined,'dice-panel');
        modules.board.renderDice(diceHost,roll?.roll??null,true,{gameId:current.gameId,eventId:roll?.eventId,diceDifficulty:roll?.diceDifficulty,settled:true});
        replayHost.append(scroll,diceHost);
        accessible(()=>applyAccessProfile(root,profile,game.gameId));
    }
    async function loadReplay(index) {
        const current=replay;
        if (!current || !validVersion(index) || index>current.version) return;
        current.controller?.abort();
        const controller = new AbortController(); current.controller=controller;
        current.index=index;current.frame=null; drawReplay('Loading replay frame…');
        try {
            const page=await api.replayFrame(code,token,index,{signal:controller.signal});
            if (!alive() || replay!==current || controller.signal.aborted || current.controller!==controller) return;
            if (page.gameId!==current.gameId || page.version!==current.version || page.frameCount!==current.version+1
                    || page.index!==index || page.frames?.length!==1 || !validGame(page.frames[0])
                    || page.frames[0].gameId!==current.gameId || page.frames[0].version!==index)
                throw new Error('Invalid replay response.');
            current.frame=page.frames[0]; drawReplay();
        } catch(error) {
            if (alive() && replay===current && !controller.signal.aborted && current.controller===controller) {
                drawReplay(error.message || 'Replay could not be loaded.');
                replayHost.append(button(doc,'Retry frame',()=>loadReplay(index)));
            }
        }
    }
    function prepareQuestion(recovery) {
        const question = game.pending?.question, answered = game.lastAnswer;
        let occurrence = recovery ? null : activeQuestionOccurrence;
        let id = recovery ? null : activeQuestionId;
        let actor = recovery ? null : activeQuestionActor;
        let dto = recovery ? null : activeQuestionDto;
        let previousAnswer = recovery ? null : previousAnswerEvent;
        if (question && (!game.pending.requiresAck || recovery && game.pending.type === 'QUESTION'
                && answered?.questionId === question.id) && occurrence !== game.pending.eventId) {
            occurrence = game.pending.eventId; id = question.id; actor = game.pending.actor;
            dto = question; previousAnswer = game.pending.requiresAck ? null : game.lastAnswerEventId;
        }
        const matchingAnswer = game.pending?.requiresAck && answered && game.lastAnswerEventId
            && game.pending.eventId === occurrence && game.pending.actor === actor
            && answered.questionId === id && game.lastAnswerEventId !== previousAnswer;
        const feedbackId = matchingAnswer ? game.lastAnswerEventId : null;
        const key = feedbackId ?? (question ? game.pending.eventId : null);
        let panel = null;
        if (recovery || key !== questionPanelId) {
            panel = element(doc, 'div', undefined, 'game-learning');
            // Reconstruct the question on a detached node. The learning module
            // consumes its private question state when rendering feedback.
            // Never mutate the live panel or cancel its Tutor before acceptance.
            if (feedbackId && dto) {
                modules.learning.renderQuestion(panel,dto,()=>false,profile);
                modules.learning.renderAnswerFeedback(panel,answered,
                    actor === color ? ()=>showTutor(feedbackId) : undefined);
            } else if (question) {
                const mayAnswer = () => learning === panel && questionPanelId === key && can('ANSWER');
                modules.learning.renderQuestion(panel,question,index =>
                    mayAnswer() ? dispatch('ANSWER',index) : false,profile,{mayAnswer});
            }
            [...panel.querySelectorAll('button')].forEach((control,i) => {
                control.dataset.focusKey = 'question-'+key+'-'+i;
            });
        }
        return {occurrence,id,actor,dto,previousAnswer,feedbackId,key,panel};
    }
    function closeTutor(){if(tutorLife){tutorLife.abort();tutorLife=undefined;report.replaceChildren();}}
    function showTutor(eventId) {
        if (!alive() || !connected || consistencyBlocked || !ownsSeat(game) || !game.lastAnswer || game.lastAnswerEventId!==eventId || !game.pending?.requiresAck || feedbackEventId!==eventId
            || game.pending.eventId!==activeQuestionOccurrence || game.pending.actor!==color) return;
        closeTutor();
        const current=new AbortController(); tutorLife=current;
        const panel=element(doc,'section',undefined,'tutor-panel'); report.replaceChildren(panel);
        modules.learning.mountTutor(panel,async request=>{
            if(current.signal.aborted || game.lastAnswerEventId!==eventId)throw new Error('Tutor conversation closed.');
            const reply=await api.request(base+'/tutor','POST',{...request,eventId},token,{signal:current.signal});
            if(current.signal.aborted || game.lastAnswerEventId!==eventId)throw new Error('Tutor conversation closed.');
            return reply;
        },()=>{if(tutorLife===current)closeTutor();});
    }
    function cancelReport() {
        reportRequest?.abort();
        reportRequest = undefined;
        if (reportVersion != null) report.replaceChildren();
        reportVersion = undefined;
    }
    async function showReport() {
        if (waiting || !mayReport() || !modules || reportRequest) return;
        const request = new AbortController();
        reportRequest = request;
        reportVersion = game.version;
        try {
            const value = await api.request(base+'/learning-report','GET',null,token,{signal:request.signal});
            if (reportRequest !== request || reportVersion !== game.version || !mayReport()) return;
            if (value?.profileId !== seatProfile) throw new Error('Learning report does not match the current player.');
            modules.learning.renderLearningReport(report,value,options.onPractice??(()=>{}));
        } catch(error) {
            if (reportRequest === request && mayReport()) say(error.message);
        } finally {
            if (reportRequest === request) reportRequest = undefined;
        }
    }
    let polling;
    function startPoll() {
        polling?.abort(); polling=new AbortController();
        const current=polling;
        const active = () => alive() && !current.signal.aborted && polling === current;
        function connection(online, message) {
            if (!active() || consistencyBlocked) return;
            connected = online;
            if (online) {
                anchorClock(game,!game.paused && !terminal(game));
                say('Reconnected.');
            } else {
                stopClock();
                cancelReport(); closeTutor();
                say(message || 'Reconnecting… Waiting for current game state.');
            }
            try { draw(); } finally { announceSnapshot(); }
        }
        api.pollRoom(code,token,room.roomVersion,game.version,next=>active() && acceptRoom(next),
            current.signal,connection).catch(error=>connection(false,error.message || 'Connection lost.'));
    }
    function destroy() {
        inFlight?.controller.abort();inFlight=null;cancelReport();closeTutor();replay?.controller?.abort();replay=null;unschedule(ticker);stopClock();life.abort();polling?.abort();accessible(() => stopAccessibleFeedback());
        if(activeGame===handle)activeGame=undefined;frame.remove();
    }
    const handle={root,dispatch,acceptRoom:(next,events)=>acceptRoom(next,events),destroy,mayLeave,setAccessProfile(next){profile=next;lastBoardVersion=-1;
        accessible(() => applyAccessProfile(root,profile,game.gameId));draw();if(replay)drawReplay();}};
    activeGame=handle;
    Promise.all([import('./board.js'),import('./learning.js')]).then(([board,learning])=>{
        if(alive()){modules={board,learning};draw();}
    }).catch(()=>{if(alive()){moduleError=true;draw();}});
    announceSnapshot(room.recentEvents);draw();startPoll();
    return handle;
}

// Single-page shell. Profile, tournament, practice and tutorial UI are provided
// by the respective modules; this file only connects their callbacks.
export async function verifyProfile(api, receipt, signal) {
    try {
        const value=await api.request('/api/profile','GET',null,receipt.token,{signal});
        const {validateReceipt}=await import('./extras.js');
        const verified=validateReceipt({token:receipt.token,profile:value});
        if(value.profileId!==receipt.profile?.profileId) return {state:'pending'};
        return {state:'authenticated',receipt:verified};
    } catch(error) {
        const invalid=[401,403].includes(error?.status) && error.errorCode==='UNAUTHORIZED';
        return {state:invalid?'invalid':'pending'};
    }
}

async function startApp(shell) {
    const doc=shell.ownerDocument;
    const root=shell.querySelector('#screen'), message=shell.querySelector('#app-message');
    const accessHost=shell.querySelector('#access-settings');
    const api=apiDefault;
    const initial=storageGet(PROFILE_KEY);
    const saved=storageGet(archiveKey);
    const others=new Map((Array.isArray(saved)?saved:[]).filter(item=>item?.receipt?.profile?.profileId)
        .map(item=>[item.receipt.profile.profileId,item]));
    function saveOthers(){
        try {sessionStorage.setItem(archiveKey,JSON.stringify([...others.values()]));return true;}
        catch {say('Cannot save this session. Stay in this tab and retry.');return false;}
    }
    function parkCurrent(){
        if(!profile){
            const seat=storageGet(SEAT_KEY);
            if(!seat)return true;
            if(!globalThis.confirm('This seat has no active profile. Keep it in this tab and continue?'))return false;
            try { sessionStorage.setItem(SEAT_KEY+'.'+seat.profileId,JSON.stringify(seat)); }
            catch {say('Cannot preserve the saved seat. Please retry.');return false;}
            storageRemove(SEAT_KEY);
            return true;
        }
        const seat=storageGet(SEAT_KEY);
        if(seat && !globalThis.confirm('Keep your seat in this tab and switch profiles?'))return false;
        others.set(profile.profile.profileId,{receipt:profile,seat});
        if(!saveOthers())return false;
        storageRemove(SEAT_KEY);
        storageRemove(PROFILE_KEY);
        profile=null;
        access=loadAccessProfile(null);
        refreshAccess();
        return true;
    }
    let verification, pending, profile=null, screen, gameReceipt, access, navEpoch=0;
    let settings, extras, profileEpoch=0;
    const say=text=>{message.textContent=text;};
    const stop=()=>{screen?.destroy?.();screen=undefined;stopAccessibleFeedback();};
    const profileApi={...api,getProfileSession:()=>profile,request:(path,method='GET',body=null,token=null,options={})=>
        api.request(path,method,body,token??(path==='/api/profile/register'?null:profile?.token??null),options)};
    access=loadAccessProfile(null);
    function refreshAccess(){
        shell.dataset.highContrast=String(access.highContrast);
        shell.style.setProperty('--shell-text-size',String(access.textPercent)+'%');
        settings?.();accessHost.replaceChildren();
        settings=mountAccessibility(accessHost,access,next=>{
            if(!saveAccessProfile(next,profile?.profile?.profileId??null)){say('Could not save accessibility settings.');return false;}
            access=next;
            shell.dataset.highContrast=String(access.highContrast);
            shell.style.setProperty('--shell-text-size',String(access.textPercent)+'%');
            if(screen?.setAccessProfile)screen.setAccessProfile(access);
            else applyAccessProfile(root,access);
            closeSettings();
            return true;
        });
    }
    function game(receipt){
        stop(); gameReceipt=receipt;
        screen=mountGame(root,receipt,api,access,{onLeave:()=>{gameReceipt=null;show('lobby');},
            onPractice:topics=>show('practice', topics)});
    }
    async function selectProfile(receipt){
        if(!receipt?.token || verification || (pending && pending!==receipt))return;
        const selection=++profileEpoch;
        verification=new AbortController();
        pending=receipt;
        stop();
        root.replaceChildren();
        say('Verifying profile…');
        if(!others.has(receipt.profile?.profileId) && !storageSet(PROFILE_KEY,receipt)){
            verification=null;
            say('Browser storage is unavailable. Keep this tab open, enable or free storage, then retry saving your profile.');
            const retry=button(doc,'Retry saving profile',()=>selectProfile(receipt));
            root.replaceChildren(retry); retry.focus(); return;
        }
        const result=await verifyProfile(api,receipt,verification.signal);
        if(selection!==profileEpoch)return;
        verification=null;
        const id=receipt.profile?.profileId;
        const restoring=others.has(id) || storageGet(SEAT_KEY+'.'+id);
        const restoreFailed=result.receipt && restoring
            && !restoreProfileSession(result.receipt,others);
        const saveFailed=result.receipt && !restoring && !storageSet(PROFILE_KEY,result.receipt);
        if(result.state==='pending' || restoreFailed || saveFailed){
            say(saveFailed ? 'Could not save the verified profile. Keep this tab open and retry after freeing browser storage.' : restoreFailed
                ? 'Could not restore your session. Your saved seat is safe. Free up browser storage and retry.'
                : 'Profile verification is temporarily unavailable. Your saved seat has been kept.');
            const retry=button(doc,saveFailed ? 'Retry saving profile' : 'Retry verification',()=>selectProfile(receipt));
            root.replaceChildren(retry);
            retry.focus();
            return;
        }
        pending=null;
        profile=result.receipt??null;
        if(!profile){
            storageRemove(PROFILE_KEY);
            if(others.delete(id))saveOthers();
        }
        access=loadAccessProfile(profile?.profile.profileId??null);
        refreshAccess();
        await show('lobby');
        if(!profile)say('This profile session is no longer valid. Your saved seat has been kept.');
    }
    async function signOut(){
        if(!profile || pending)return;
        if(!globalThis.confirm('Revoke this profile session? You will lose access to its saved seat and cannot sign back in by name.'))return;
        pending=profile;
        try {
            await api.request('/api/profile/session','DELETE',null,profile.token);
        } catch(error) {
            if(!([401,403].includes(error?.status) && error.errorCode==='UNAUTHORIZED')){
                say('Sign-out was not confirmed. Retry when connected.');return;
            }
        } finally {pending=null;}
        others.delete(profile.profile.profileId);saveOthers();
        storageRemove(SEAT_KEY);storageRemove(PROFILE_KEY);
        profile=null;access=loadAccessProfile(null);refreshAccess();
        show('switch');
    }
    function chooser(){
        root.append(element(doc,'h2','Change profile'));
        if(profile){
            root.append(element(doc,'p','Signed in as '+profile.profile.name),
                button(doc,'Edit profile',()=>show('profile')));
        }
        for(const {receipt} of others.values()){
            if(receipt.profile.profileId===profile?.profile.profileId)continue;
            root.append(button(doc,'Use '+receipt.profile.name,()=>{
                if(!pending && parkCurrent())void selectProfile(receipt);
            }));
        }
        root.append(button(doc,'Create a new profile',()=>{
            if(!pending && parkCurrent())show('create');
        }));
        if(profile)root.append(button(doc,'Sign out',signOut));
        root.append(element(doc,'p','Only sessions in this tab are available. Without a valid session, a name or ID cannot restore access.'),
            button(doc,'Back to lobby',()=>show('lobby')));
    }
    async function show(name, recommendedTopics = []){
        if(pending)return;
        if(gameReceipt && screen?.mayLeave && !screen.mayLeave()) {
            say('Save the final game before leaving. Retry Save game if needed.');return;
        }
        if(gameReceipt&&name!=='game'&&!globalThis.confirm('Return to the menu? You can reconnect from the lobby.'))return;
        const epoch=++navEpoch;profileEpoch++;stop();gameReceipt=null;root.replaceChildren();say('');
        shell.querySelectorAll('[data-screen]').forEach(node=>{if(node.dataset.screen===name)node.setAttribute('aria-current','page');else node.removeAttribute('aria-current');});
        applyAccessProfile(root,access);
        if(name==='lobby'){
            screen=mountLobby(root,api,game,{profileSession:profile,onProfileRequired:()=>show(profile||others.size||storageGet(SEAT_KEY)?'switch':'profile')});return;
        }
        if(name==='switch'){chooser();return;}
        if(!profile && name!=='create' && (others.size || storageGet(SEAT_KEY))){chooser();return;}
        if(!profile&&name!=='profile'&&name!=='create'){show('profile');return;}
        try{
            extras??=await import('./extras.js');
            if(epoch!==navEpoch)return;
            if(name==='profile'||name==='create'){
                if(profile)root.append(button(doc,'Change profile',()=>show('switch')));
                screen=extras.mountProfile(root,profileApi,selectProfile,{create:name==='create'});
            }
            else if(name==='practice') {
                const topics=Array.isArray(recommendedTopics) ? [...new Set(recommendedTopics)].filter(nonempty).slice(0,3) : [];
                screen=extras.mountPractice(root,profileApi,
                    (sessionId,request)=>profileApi.request('/api/practice/'+sessionId+'/tutor','POST',request),
                    ()=>show('report'), {recommendedTopics:topics});
            }
            else if(name==='tutorial')screen=extras.mountTutorial(root,profileApi,()=>show('lobby'));
            else if(name==='tournament')screen=extras.mountTournament(root,profileApi,async receipt=>{
                if (receipt?.code && !receipt.token) {
                    await show('lobby');
                    if (navEpoch===epoch+1) say('Match room created. Share this code with the participants: '+receipt.code);
                } else if(receipt?.room?.started)game(receipt);
                else{show('lobby');screen?.acceptReceipt?.(receipt);}
            });
            else if(name==='report'){
                const learning=await import('./learning.js');
                const report=await profileApi.request('/api/profile/report');
                if(epoch===navEpoch)learning.renderLearningReport(root,report,topics=>show('practice', topics));
            }
        }catch(error){if(epoch===navEpoch)say('Unable to open this screen. '+(error.message??''));}
    }
    shell.querySelectorAll('[data-screen]').forEach(node=>node.addEventListener('click',()=>show(node.dataset.screen)));
    const accessButton=shell.querySelector('#access-button'), accessClose=shell.querySelector('#access-close');
    function closeSettings(){accessHost.hidden=true;accessClose.hidden=true;accessButton.setAttribute('aria-expanded','false');accessButton.focus();}
    accessButton.addEventListener('click',()=>{
        if(!accessHost.hidden){closeSettings();return;}
        accessHost.hidden=false;accessClose.hidden=false;accessButton.setAttribute('aria-expanded','true');
        refreshAccess();accessHost.querySelector('input,select,button')?.focus();
    });
    accessClose.addEventListener('click',closeSettings);
    globalThis.addEventListener('pagehide',()=>{profileEpoch++;verification?.abort();stop();settings?.();});
    refreshAccess();
    if(initial?.token)await selectProfile(initial);
    else show('lobby');
}
if (typeof document !== 'undefined') {
    const shell=document.querySelector('[data-tigger-app]');
    if(shell)startApp(shell).catch(()=>{shell.querySelector('#app-message').textContent='Unable to start the application.';});
}
