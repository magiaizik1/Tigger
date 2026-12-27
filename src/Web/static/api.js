// Same-origin transport for the TIGGER web client. No game logic or token storage.
const REQUEST_TIMEOUT = 15_000;
const POLL_TIMEOUT = 25_000; // Server holds /events for at most 20 seconds.
const MIN_UNCHANGED_INTERVAL = 250;
const FIRST_RETRY = 250;
const MAX_RETRY = 5_000;
const METHODS = new Set(['GET', 'POST', 'PUT', 'PATCH', 'DELETE']);

export class ApiError extends Error {
    constructor(message, {status = 0, errorCode = 'NETWORK_ERROR', snapshot = null,
            retryAfterMs = 0} = {}) {
        super(message);
        this.name = 'ApiError';
        this.status = status;
        this.errorCode = errorCode;
        this.snapshot = snapshot;
        this.retryAfterMs = retryAfterMs;
    }
}

function abortError() {
    return new DOMException('Request cancelled.', 'AbortError');
}

function validateToken(token) {
    if (token !== null && (typeof token !== 'string'
            || !/^[A-Za-z0-9._~+/-]+={0,2}$/.test(token) || token.length > 512)) {
        throw new TypeError('Invalid bearer token.');
    }
}

function apiUrl(path, token) {
    // Only relative API routes are allowed, even if an absolute URL has the same origin.
    if (typeof path !== 'string' || !path.startsWith('/api/') || path.includes('\\')
            || /[\x00-\x20\x7f]/.test(path) || path.includes('#')) {
        throw new TypeError('A relative API path is required.');
    }
    const origin = globalThis.location?.origin;
    if (!origin || origin === 'null') throw new TypeError('The application must be served over HTTP.');
    const url = new URL(path, origin);
    // HTTPS for external deployments; localhost and numeric private LAN addresses
    // are permitted only for the documented private development/demo setup.
    const host = url.hostname.toLowerCase();
    const octets = host.split('.').map(Number);
    const privateIPv4 = octets.length === 4 && octets.every(n => Number.isInteger(n) && n >= 0 && n <= 255)
        && (octets[0] === 127 || octets[0] === 10 || (octets[0] === 192 && octets[1] === 168)
            || (octets[0] === 172 && octets[1] >= 16 && octets[1] <= 31));
    if (url.protocol !== 'https:' && !(url.protocol === 'http:'
            && (host === 'localhost' || host === '[::1]' || privateIPv4))) {
        throw new TypeError('Use HTTPS outside localhost or a private LAN test environment.');
    }
    const rawPath = path.split('?')[0];
    // Do not accept ambiguous or traversal paths, including percent-encoded slashes/dots.
    if (url.origin !== origin || !url.pathname.startsWith('/api/')
            || url.pathname !== rawPath || /%(?:2e|2f|5c|25)/i.test(rawPath)
            || rawPath.includes('//') || rawPath.split('/').some(part => part === '.' || part === '..')) {
        throw new TypeError('Invalid API path.');
    }
    for (const [key, value] of url.searchParams) {
        if (/token|authorization/i.test(key) || (token !== null && (key.includes(token) || value.includes(token)))) {
            throw new TypeError('Bearer credentials must not be in the URL.');
        }
    }
    if (token !== null && (() => {
        try { return decodeURIComponent(rawPath).includes(token); } catch { return true; }
    })()) throw new TypeError('Bearer credentials must not be in the URL.');
    return url;
}

function scopedAbort(signal, timeoutMs) {
    const controller = new AbortController();
    let timedOut = false;
    const abort = () => controller.abort();
    if (signal?.aborted) abort();
    else signal?.addEventListener('abort', abort, {once: true});
    const timer = setTimeout(() => { timedOut = true; controller.abort(); }, timeoutMs);
    return {
        signal: controller.signal,
        timedOut: () => timedOut,
        dispose() {
            clearTimeout(timer);
            signal?.removeEventListener('abort', abort);
        }
    };
}

function retryAfter(response) {
    const raw = response.headers.get('Retry-After');
    if (!raw) return 0;
    const seconds = /^\d+$/.test(raw) ? Number(raw) * 1000 : Date.parse(raw) - Date.now();
    // The delay remains abortable; cap only at the largest practical JS timer.
    return Number.isFinite(seconds) ? Math.min(2_147_000_000, Math.max(0, seconds)) : 0;
}

function jsonContent(response) {
    return /^(application\/json|application\/[\w.+-]+\+json)(?:\s*;|\s*$)/i.test(
        response.headers.get('Content-Type') || '');
}

function httpError(response, payload) {
    const status = response.status;
    const messages = {
        400: 'Invalid request.', 401: 'Sign in or reconnect to continue.',
        403: 'This action is not permitted.', 404: 'The requested resource no longer exists.',
        409: 'The game state has changed. Review the latest state before trying again.',
        429: 'Too many requests. Please wait and try again.'
    };
    const serverCode = typeof payload?.errorCode === 'string'
        && /^[A-Za-z0-9_-]{1,80}$/.test(payload.errorCode) ? payload.errorCode : null;
    const codeMessages = {
        STALE_VERSION: 'The game state has changed. Review the latest state before trying again.',
        DUPLICATE_COMMAND: 'This command was already submitted. Check the latest state.',
        INVALID_COMMAND: 'This command is not valid.',
        NOT_YOUR_TURN: 'Wait until your turn.',
        INVALID_PHASE: 'This action is not available right now.',
        PAUSED: 'The game is paused.', FINISHED: 'The game has finished.',
        INVALID_INPUT: 'Review the supplied input.', ROOM_FULL: 'This room is full.'
    };
    const detail = status >= 400 && status < 500 && Object.hasOwn(codeMessages, serverCode)
        ? codeMessages[serverCode] : null;
    // Never pass a server stack trace / raw HTML / diagnostics to the UI.
    // Only a conflict can carry an authorized recovery snapshot under the contract.
    return new ApiError(detail || messages[status] || (status >= 500
        ? 'The server is temporarily unavailable.' : 'The request could not be completed.'), {
        status, errorCode: serverCode || 'HTTP_' + status,
        snapshot: status === 409 && payload?.snapshot && typeof payload.snapshot === 'object'
            ? payload.snapshot : null,
        retryAfterMs: retryAfter(response)
    });
}

/**
 * Send exactly one HTTP request. A mutation is NEVER automatically replayed.
 * On HTTP 409, catch ApiError and inspect its snapshot; do not change expectedVersion
 * and resubmit the old command. The view must compare versions before rendering.
 * Optional fifth argument provides an AbortSignal/timeout without changing the plan's API.
 */
export async function request(path, method = 'GET', body = null, token = null, options = {}) {
    if (!METHODS.has(method)) throw new TypeError('Unsupported HTTP method.');
    validateToken(token);
    const url = apiUrl(path, token);
    if (method === 'GET' && body !== null) throw new TypeError('GET must not have a body.');
    const timeoutMs = options.timeoutMs ?? REQUEST_TIMEOUT;
    if (!Number.isSafeInteger(timeoutMs) || timeoutMs <= 0 || timeoutMs > 2_147_000_000) {
        throw new TypeError('Invalid request timeout.');
    }
    if (options.signal?.aborted) throw abortError();
    const headers = new Headers({Accept: 'application/json'});
    if (token !== null) headers.set('Authorization', 'Bearer ' + token);
    let encoded;
    if (body !== null) {
        encoded = JSON.stringify(body);
        if (typeof encoded !== 'string') throw new TypeError('A JSON request body is required.');
        headers.set('Content-Type', 'application/json; charset=UTF-8');
    }
    const scope = scopedAbort(options.signal, timeoutMs);
    try {
        const response = await fetch(url, {
            method, headers, body: encoded, signal: scope.signal,
            cache: 'no-store', credentials: 'omit', redirect: 'error',
            mode: 'same-origin', referrerPolicy: 'no-referrer'
        });
        if (scope.signal.aborted) throw abortError();
        if (response.status === 204) return null;
        let payload;
        if (jsonContent(response)) {
            try { payload = await response.json(); }
            catch (error) {
                if (scope.signal.aborted) throw error;
                if (response.ok) throw new ApiError('The server returned invalid JSON.', {
                    status: response.status, errorCode: 'INVALID_RESPONSE'
                });
            }
        }
        if (scope.signal.aborted) throw abortError();
        // Public room/command replies may carry the same presentation contract
        // as replay, including an authorized conflict snapshot.
        if ((response.ok || response.status === 409) && /^\/api\/rooms(?:\/|$)/.test(url.pathname)) {
            for (const game of [payload?.game, payload?.room?.game, payload?.snapshot]) {
                if (game != null && !validSnapshotPresentation(game)) {
                    throw new ApiError('The server returned invalid game presentation data.', {
                        status: response.status, errorCode: 'INVALID_RESPONSE'
                    });
                }
            }
        }
        if (!response.ok) throw httpError(response, payload);
        if (payload === undefined) throw new ApiError('The server did not return JSON.', {
            status: response.status, errorCode: 'INVALID_RESPONSE'
        });
        return payload;
    } catch (error) {
        if (options.signal?.aborted) throw abortError();
        if (scope.timedOut()) throw new ApiError('The request timed out. Check the latest state before retrying.', {
            errorCode: 'TIMEOUT'
        });
        if (error instanceof ApiError) throw error;
        throw new ApiError('Unable to contact the server. Check your connection.');
    } finally {
        scope.dispose();
    }
}

/** Fetch one bounded replay frame using the room seat bearer (never a profile token). */
export async function replayFrame(code, token, index = 0, options = {}, transport = request) {
    if (typeof code !== 'string' || !/^[A-Z0-9]{6,8}$/.test(code)
            || !validVersion(index) || index > 2147483647 || !token)
        throw new TypeError('Invalid replay request.');
    validateToken(token);
    if (options.signal?.aborted) throw abortError();
    const page = await transport('/api/rooms/' + code + '/replay?index=' + index,
        'GET', null, token, options);
    if (options.signal?.aborted) throw abortError();
    if (!page || !replayId(page.gameId) || !validVersion(page.version) || page.version >= 2147483647
            || !Number.isSafeInteger(page.frameCount) || page.frameCount !== page.version + 1
            || page.index !== index || index >= page.frameCount
            || !Array.isArray(page.frames) || page.frames.length !== 1
            || !validReplaySnapshot(page.frames[0])
            || page.frames[0].gameId !== page.gameId || page.frames[0].version !== index) {
        throw new ApiError('Invalid replay response.', {errorCode:'INVALID_RESPONSE'});
    }
    return page;
}

// An API consumer may render a frame without mounting game.js. Validate the
// complete public snapshot contract here, including all nested render data.
const replayId = value => typeof value === 'string'
    && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);
const replayObject = value => value !== null && typeof value === 'object' && !Array.isArray(value);
const replayFields = (value, fields) => replayObject(value)
    && Object.keys(value).length === fields.length && fields.every(field => Object.hasOwn(value, field));
const replayText = value => typeof value === 'string' && value.trim().length > 0;
const replayList = (value, valid) => Array.isArray(value) && value.every(valid);
const replayColor = value => ['RED','BLUE','GREEN','YELLOW'].includes(value);
const replayDifficulty = value => ['EASY','MEDIUM','HARD'].includes(value);
const replayState = value => ['CASTLE','COMMON_PATH','HOME_PATH','FINISHED'].includes(value);
const replayOnPath = value => ['COMMON_PATH','HOME_PATH'].includes(value);
const replayUnit = value => Number.isFinite(value) && value >= 0 && value <= 1;
const replayPosition = value => replayObject(value) && replayText(value.pathId) && validVersion(value.squareIndex);
const replayDie = value => Number.isInteger(value) && value >= 1 && value <= 6;
const replayAnswerIndex = value => validVersion(value) && value < 4;

// Mirror the public LastRollDto and SaveStatusDto contracts. Legacy snapshots
// omit both fields; neither a legal roll nor a final phase implies a receipt.
export function validSnapshotPresentation(game) {
    if (!replayObject(game)) return false;
    const hasRoll = Object.hasOwn(game, 'lastRoll');
    const hasStatus = Object.hasOwn(game, 'saveStatus');
    if (!hasRoll && !hasStatus) return true;
    if (!hasRoll || !hasStatus || !replayId(game.gameId) || !validVersion(game.version)) return false;
    const last = game.lastRoll;
    if (last !== null) {
        if (!replayFields(last, ['eventId','version','actor','commandType','diceDifficulty','roll'])
                || !replayId(last.eventId) || !validVersion(last.version)
                || last.version === 0 || last.version > game.version
                || !replayColor(last.actor) || !Array.isArray(game.players)
                || !game.players.some(p => p?.color === last.actor)
                || !replayDifficulty(last.diceDifficulty)
                || !['ROLL','SPECIAL_ROLL','OPPONENT_ROLL'].includes(last.commandType)) return false;
        const other = last.commandType === 'OPPONENT_ROLL';
        if (last.diceDifficulty !== (other ? 'EASY' : game.difficulty)) return false;
        const roll = last.roll, special = last.commandType === 'SPECIAL_ROLL';
        if (!replayFields(roll, ['regular','multiplier','kind','commonSteps','homeSteps'])
                || !replayDie(roll.regular)
                || roll.kind !== (special ? 'SPECIAL' : 'NORMAL')) return false;
        const usesMultiplier = special || last.diceDifficulty !== 'EASY';
        if (usesMultiplier ? !replayDie(roll.multiplier)
                || (!special && last.diceDifficulty === 'MEDIUM' && roll.multiplier > 3)
                : roll.multiplier !== null) return false;
        if (roll.homeSteps !== roll.regular
                || roll.commonSteps !== (usesMultiplier ? roll.regular * (roll.multiplier - 1) : roll.regular))
            return false;
    }
    const status = game.saveStatus;
    return status === null || (replayFields(status, ['gameId','version','state']) && replayId(status.gameId)
            && status.gameId === game.gameId && status.version === game.version
            && ['PENDING','ERROR','SUCCESS'].includes(status.state));
}

function validReplaySnapshot(value) {
    if (!validSnapshotPresentation(value) || !replayId(value.gameId) || !validVersion(value.version)
            || !replayDifficulty(value.difficulty)
            || !['WAITING_FOR_ROLL','WAITING_FOR_SELECTION','RESOLVING','WAITING_FOR_EVENT','GAME_FINISHED'].includes(value.phase)
            || typeof value.paused !== 'boolean' || typeof value.abandoned !== 'boolean'
            || !validVersion(value.elapsedMillis) || typeof value.notice !== 'string'
            || typeof value.startedAt !== 'string' || !Number.isFinite(Date.parse(value.startedAt))
            || !['activePlayer','roll','pending','lastAnswer','lastAnswerEventId'].every(key => Object.hasOwn(value,key))
            || !(value.activePlayer === null || replayColor(value.activePlayer))) return false;

    if (!replayList(value.players,p=>replayObject(p) && replayId(p.profileId) && replayText(p.name)
            && replayColor(p.color) && ['HUMAN','BOT'].includes(p.kind)
            && replayText(p.avatarId) && replayText(p.tokenStyle) && validVersion(p.finishedTokens)
            && p.finishedTokens <= 4) || value.players.length < 2 || value.players.length > 4) return false;
    const colors = new Set(value.players.map(p=>p.color));
    if (colors.size !== value.players.length || new Set(value.players.map(p=>p.profileId)).size !== colors.size
            || (value.activePlayer !== null && !colors.has(value.activePlayer))) return false;

    if (!replayList(value.cells,c=>replayObject(c) && replayText(c.pathId) && validVersion(c.index)
            && ['NORMAL','START','SAFE','ARROW','QUESTION','SURPRISE','HOME'].includes(c.type)
            && (c.owner === null || replayColor(c.owner))
            && (c.type === 'QUESTION' ? replayDifficulty(c.questionDifficulty) : c.questionDifficulty === null)
            && [c.x,c.y,c.w,c.h].every(replayUnit) && c.w > 0 && c.h > 0
            && c.x+c.w <= 1.000000001 && c.y+c.h <= 1.000000001) || !value.cells.length) return false;
    if (!replayList(value.tokens,t=>replayObject(t) && validVersion(t.tokenId) && colors.has(t.owner)
            && replayState(t.state) && replayUnit(t.x) && replayUnit(t.y)
            && (replayOnPath(t.state) ? replayText(t.pathId) && validVersion(t.index)
                : t.pathId === null && t.index === null)) || value.tokens.length !== 4 * colors.size
            || new Set(value.tokens.map(t=>t.tokenId)).size !== value.tokens.length
            || [...colors].some(color=>value.tokens.filter(t=>t.owner===color).length!==4)) return false;
    if (!replayList(value.legalMoves,m=>replayObject(m) && validVersion(m.tokenId)
            && value.tokens.some(t=>t.tokenId===m.tokenId) && replayState(m.destinationState)
            && replayList(m.path,replayPosition)
            && (replayOnPath(m.destinationState) ? replayPosition(m.destination) : m.destination === null))
            || !replayList(value.allowedCommands,c=>['ROLL','SPECIAL_ROLL','SELECT_TOKEN','ANSWER','SELECT_OPPONENT',
                'OPPONENT_ROLL','SELECT_OPPONENT_TOKEN','ACK','PAUSE','RESUME','ABANDON'].includes(c))
            || !replayList(value.ranking,c=>colors.has(c)) || new Set(value.ranking).size!==value.ranking.length) return false;
    const roll = value.roll;
    if (roll !== null && !(replayObject(roll) && replayDie(roll.regular) && ['NORMAL','SPECIAL'].includes(roll.kind)
            && validVersion(roll.commonSteps) && validVersion(roll.homeSteps)
            && (roll.multiplier===null ? roll.kind==='NORMAL' : replayDie(roll.multiplier)))) return false;
    const answer=value.lastAnswer;
    if (answer === null ? value.lastAnswerEventId !== null : !(replayId(value.lastAnswerEventId)
            && replayObject(answer) && validVersion(answer.questionId) && answer.questionId>0
            && replayAnswerIndex(answer.selectedIndex) && replayAnswerIndex(answer.correctIndex)
            && answer.correct === (answer.selectedIndex===answer.correctIndex) && Number.isSafeInteger(answer.movementDelta))) return false;
    const pending=value.pending;
    if (pending === null) return true;
    if (!replayObject(pending) || !replayId(pending.eventId) || !colors.has(pending.actor)
            || typeof pending.requiresAck !== 'boolean'
            || !(pending.type===null ? pending.requiresAck : ['QUESTION','OPPONENT_SELECTION','OPPONENT_ROLL',
                'OPPONENT_TOKEN_SELECTION','SPECIAL_TURN'].includes(pending.type))
            || !replayList(pending.opponents,c=>colors.has(c)) || !replayList(pending.eligibleTokenIds,validVersion)) return false;
    const q=pending.question;
    return q===null ? pending.type!=='QUESTION'||pending.requiresAck
        : pending.type==='QUESTION' && replayObject(q) && validVersion(q.id) && q.id>0 && replayText(q.topic)
            && replayDifficulty(q.difficulty) && replayText(q.text) && replayList(q.options,replayText) && q.options.length===4
            && !Object.hasOwn(q, 'correctIndex');
}

function validVersion(value) {
    return Number.isSafeInteger(value) && value >= 0;
}

/** Version gate also usable by game.js when a command response and long poll race. */
export function isNewerRoomSnapshot(snapshot, roomVersion, gameVersion) {
    if (!snapshot || !validVersion(snapshot.roomVersion)
            || !validVersion(roomVersion) || !validVersion(gameVersion)
            || (snapshot.game != null && (!validVersion(snapshot.game.version)
                || !validSnapshotPresentation(snapshot.game)))) return false;
    const nextGameVersion = snapshot.game?.version ?? 0;
    return snapshot.roomVersion >= roomVersion && nextGameVersion >= gameVersion
        && (snapshot.roomVersion > roomVersion || nextGameVersion > gameVersion);
}

/** Commands return a GameSnapshot, not a RoomSnapshot; a different game is never a newer turn. */
export function isNewerGameSnapshot(snapshot, current) {
    return !!snapshot?.gameId && validSnapshotPresentation(snapshot) && snapshot.gameId === current?.gameId
        && validVersion(snapshot.version) && validVersion(current.version)
        && snapshot.version > current.version;
}

/** Legacy snapshots omit the lock; present values must be authoritative booleans. */
export function validLobbyLock(snapshot) {
    return !!snapshot && (!Object.hasOwn(snapshot, 'lobbyLocked') || typeof snapshot.lobbyLocked === 'boolean');
}

function validateRoomSnapshot(snapshot, code) {
    if (!snapshot || snapshot.code !== code || !validVersion(snapshot.roomVersion)
            || typeof snapshot.started !== 'boolean'
            || !validLobbyLock(snapshot)
            || !Object.hasOwn(snapshot, 'game')
            || snapshot.started !== (snapshot.game !== null)
            || (snapshot.game !== null && (typeof snapshot.game.gameId !== 'string'
                || !snapshot.game.gameId || !validVersion(snapshot.game.version)
                || !validSnapshotPresentation(snapshot.game)))) {
        throw new ApiError('The server returned an invalid room snapshot.', {
            errorCode: 'INVALID_RESPONSE', status: 200
        });
    }
}

function wait(ms, signal) {
    if (signal?.aborted) return Promise.reject(abortError());
    return new Promise((resolve, reject) => {
        function aborted() {
            clearTimeout(timer);
            reject(abortError());
        }
        const timer = setTimeout(() => {
            signal?.removeEventListener('abort', aborted);
            resolve();
        }, ms);
        signal?.addEventListener('abort', aborted, {once: true});
    });
}

function transient(error) {
    return error instanceof ApiError && (
        (error.status === 0 && (error.errorCode === 'NETWORK_ERROR' || error.errorCode === 'TIMEOUT'))
        || error.status === 408 || error.status === 429 || error.status >= 500);
}

/**
 * Long poll one room until its caller aborts (normal completion) or a permanent
 * protocol/auth error occurs (rejected promise). Only subsequent newer snapshots
 * reach onSnapshot, except that opted-in consumers can revalidate an unchanged
 * frame after a transient outage. Returning false leaves the connection offline
 * and does not advance the cursor. The optional callback receives false/true.
 * Start with the versions from the existing join/get receipt.
 * Each poll waits for the previous one and the callback. Only this read-only
 * request is retried. The owning screen must abort on leave/reconnect/navigation.
 */
export async function pollRoom(code, token, roomVersion, gameVersion, onSnapshot, signal, onConnection) {
    if (typeof code !== 'string' || !/^[A-Za-z0-9]{6,8}$/.test(code)) {
        throw new TypeError('Invalid room code.');
    }
    validateToken(token);
    if (token === null || !validVersion(roomVersion) || !validVersion(gameVersion)
            || typeof onSnapshot !== 'function' || !signal || typeof signal.addEventListener !== 'function') {
        throw new TypeError('Room credentials, versions, callback and AbortSignal are required.');
    }
    let recovering = false;
    let rv = roomVersion;
    let gv = gameVersion;
    let backoff = FIRST_RETRY;
    while (!signal.aborted) {
        const began = performance.now();
        let snapshot;
        try {
            snapshot = await request(`/api/rooms/${code}/events?rv=${rv}&gv=${gv}`,
                'GET', null, token, {signal, timeoutMs: POLL_TIMEOUT});
            if (signal.aborted) return;
            // The agreed server returns a complete snapshot even on timeout.
            // Tolerate an empty 204 as unchanged without creating a busy loop.
            if (snapshot !== null) validateRoomSnapshot(snapshot, code);
        } catch (error) {
            if (signal.aborted) return;
            if (!transient(error)) throw error;
            if (!recovering && onConnection) {
                recovering = true;
                onConnection(false);
            }
            try { await wait(Math.max(backoff, error.retryAfterMs), signal); }
            catch (abort) { if (signal.aborted) return; throw abort; }
            backoff = Math.min(backoff * 2, MAX_RETRY);
            continue;
        }
        backoff = FIRST_RETRY;
        const sameCursor = recovering && snapshot != null && snapshot.roomVersion === rv
            && (snapshot.game?.version ?? 0) === gv;
        if ((sameCursor || isNewerRoomSnapshot(snapshot, rv, gv)) && !signal.aborted) {
            // A consumer can reject a malformed snapshot without advancing the cursor.
            if (await onSnapshot(snapshot) !== false) {
                if (signal.aborted) return;
                if (recovering) {
                    recovering = false;
                    onConnection(true);
                }
                rv = snapshot.roomVersion;
                gv = snapshot.game?.version ?? 0;
                continue;
            }
        }
        {
            // A real long-poll timeout already waited. Only throttle unexpectedly
            // early unchanged/stale replies, so a faulty server cannot create a busy loop.
            const remaining = MIN_UNCHANGED_INTERVAL - (performance.now() - began);
            if (remaining > 0) {
                try { await wait(remaining, signal); }
                catch (abort) { if (signal.aborted) return; throw abort; }
            }
        }
    }
}
