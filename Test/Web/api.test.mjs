// Run from the repository: node --test Test/Web/api.test.mjs (Node 22+).
// Real loopback HTTP server, no production server or external network required.
import {test, beforeEach, afterEach} from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {once} from 'node:events';
import {ApiError, request, pollRoom, replayFrame, isNewerRoomSnapshot, isNewerGameSnapshot}
    from '../../src/Web/static/api.js';

const CODE = 'ABC123';
const TOKEN = 'test-seat-token-000000000000000000000000000';
const PROFILE_TOKEN = 'test-profile-token-0000000000000000000000';
let server, handler, requests, origin;

beforeEach(async () => {
    requests = [];
    handler = (_req, res) => json(res, 200, {});
    server = http.createServer(async (req, res) => {
        try {
            let body = '';
            for await (const chunk of req) body += chunk.toString('utf8');
            const entry = {
                method: req.method, url: req.url, headers: req.headers,
                body: body ? JSON.parse(body) : null
            };
            requests.push(entry);
            await handler(entry, res);
        } catch {
            if (!res.headersSent) json(res, 500, {errorCode: 'INTERNAL_ERROR'});
            else res.destroy();
        }
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    origin = 'http://127.0.0.1:' + server.address().port;
    Object.defineProperty(globalThis, 'location', {configurable: true, value: {origin}});
});
afterEach(async () => {
    server.closeAllConnections();
    server.close();
    await once(server, 'close');
    delete globalThis.location;
});
function json(res, status, body, headers = {}) {
    res.writeHead(status, {'Content-Type': 'application/json; charset=UTF-8', ...headers});
    res.end(JSON.stringify(body));
}
function room(rv, gv = null, overrides = {}) {
    return {
        code: CODE, roomVersion: rv, started: gv !== null,
        game: gv === null ? null : {gameId: 'game-id', version: gv},
        recentEvents: [], ...overrides
    };
}
function latch() {
    let complete;
    const promise = new Promise(resolve => { complete = resolve; });
    return {promise, complete};
}
function withDeadline(promise, ms = 5_000) {
    let timer;
    return Promise.race([promise, new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error('Test deadline exceeded.')), ms);
    })]).finally(() => clearTimeout(timer));
}

test('JSON requests send the correct bearer, content type, and unmodified UTF-8 body', async () => {
    const body = {name: 'מגי 😀', avatarId: 'cat', tokenStyle: 'circle'};
    handler = (req, res) => json(res, 200, {received: req.body});
    assert.deepEqual(await request('/api/profile', 'PUT', body, PROFILE_TOKEN), {received: body});
    assert.equal(requests[0].method, 'PUT');
    assert.equal(requests[0].url, '/api/profile');
    assert.equal(requests[0].headers.authorization, 'Bearer ' + PROFILE_TOKEN);
    assert.match(requests[0].headers['content-type'], /^application\/json; charset=UTF-8$/i);
    assert.equal(requests[0].headers.accept, 'application/json');
    assert.equal(requests[0].headers.cookie, undefined);
    await request('/api/profile/register', 'POST', body);
    assert.equal(requests[1].headers.authorization, undefined);
    await request('/api/rooms/' + CODE, 'GET', null, TOKEN);
    assert.equal(requests[2].headers.authorization, 'Bearer ' + TOKEN);
    assert.equal(requests[2].body, null);
});

test('204 leave accepts an empty response body', async () => {
    handler = (_req, res) => { res.writeHead(204); res.end(); };
    assert.equal(await request('/api/rooms/' + CODE + '/leave', 'POST', {}, TOKEN), null);
    assert.equal(requests.length, 1);
});

test('cross-origin, traversal, URL credentials and invalid tokens are rejected before networking', async () => {
    for (const path of [
        origin + '/api/profile', '//other.example/api/profile', 'https://other.example/api/profile',
        '/api/../other', '/api/%2e%2e/other', '/api/%252e%252e', '/api/profile%2fprivate',
        '/api//profile', '/api/\\other', '/api/profile#private', '/api/rooms?token=abc',
        '/api/rooms?x=' + TOKEN, '/api/rooms/' + TOKEN,
        '/api/rooms/prefix-' + TOKEN + '-suffix', '/api/rooms?' + TOKEN + '=1',
        '/api/rooms?prefix' + TOKEN + '=1'
    ]) await assert.rejects(request(path, 'GET', null, TOKEN), TypeError, path);
    await assert.rejects(request('/api/profile', 'GET', null, 'hello\r\nInjected: header'), TypeError);
    await assert.rejects(request('/api/profile', 'GET', {}, TOKEN), TypeError);
    assert.equal(requests.length, 0);
});

test('redirects cannot forward bearer tokens or replay a mutation', async () => {
    handler = (_req, res) => { res.writeHead(307, {Location: '/api/redirect-target'}); res.end(); };
    await assert.rejects(request('/api/rooms', 'POST', {}, PROFILE_TOKEN),
        error => error instanceof ApiError && error.errorCode === 'NETWORK_ERROR');
    assert.equal(requests.length, 1);
    assert.equal(requests[0].url, '/api/rooms');
});

test('409 retains authoritative snapshot and errorCode without resubmitting the command', async () => {
    const command = {commandId: 'command-1', expectedVersion: 4, actor: 'RED',
        type: 'ROLL', value: null, targetColor: null};
    const snapshot = {gameId: 'game-id', version: 5};
    handler = (_req, res) => json(res, 409, {accepted: false, errorCode: 'STALE_VERSION',
        message: 'Version changed', snapshot, events: []});
    await assert.rejects(request('/api/rooms/' + CODE + '/commands', 'POST', command, TOKEN),
        error => {
            assert.ok(error instanceof ApiError);
            assert.equal(error.status, 409);
            assert.equal(error.errorCode, 'STALE_VERSION');
            assert.deepEqual(error.snapshot, snapshot);
            return true;
        });
    assert.equal(requests.length, 1);
    assert.deepEqual(requests[0].body, command);
    assert.equal(command.expectedVersion, 4);
});

test('unauthorized snapshots and raw server errors are not exposed', async () => {
    handler = (_req, res) => json(res, 403, {errorCode: 'UNAUTHORIZED',
        message: 'Private stack trace', snapshot: {private: true}});
    await assert.rejects(request('/api/profile', 'GET', null, TOKEN), error =>
        error.status === 403 && error.snapshot === null
        && error.errorCode === 'UNAUTHORIZED' && !error.message.includes('stack'));
    handler = (_req, res) => {
        res.writeHead(500, {'Content-Type': 'text/html'});
        res.end('<html>DB diagnostics</html>');
    };
    await assert.rejects(request('/api/profile', 'GET', null, TOKEN), error =>
        error.status === 500 && error.errorCode === 'HTTP_500' && !error.message.includes('DB'));
});

test('malformed successful responses fail explicitly; JSON null and arrays remain valid', async () => {
    handler = (_req, res) => {
        res.writeHead(200, {'Content-Type': 'application/json'});
        res.end('{not json');
    };
    await assert.rejects(request('/api/profile'), error =>
        error instanceof ApiError && error.errorCode === 'INVALID_RESPONSE');
    handler = (_req, res) => { res.writeHead(200, {'Content-Type': 'text/html'}); res.end('Not JSON'); };
    await assert.rejects(request('/api/profile'), error => error.errorCode === 'INVALID_RESPONSE');
    handler = (_req, res) => json(res, 200, null);
    assert.equal(await request('/api/profile'), null);
    handler = (_req, res) => json(res, 200, [1, 2, 3]);
    assert.deepEqual(await request('/api/profile'), [1, 2, 3]);
});

test('timeout of an uncertain mutation never retries', async () => {
    handler = (_req, res) => {
        // Send a partial body and keep the response open, so timeout covers body reads.
        res.writeHead(200, {'Content-Type': 'application/json'});
        res.write('{"accepted":');
    };
    await assert.rejects(request('/api/rooms/' + CODE + '/commands', 'POST',
        {commandId: 'command-1'}, TOKEN, {timeoutMs: 150}),
        error => error instanceof ApiError && error.errorCode === 'TIMEOUT');
    assert.equal(requests.length, 1);
});

test('version gates accept only advances in the same room/game state', () => {
    assert.equal(isNewerRoomSnapshot(room(2), 1, 0), true);
    assert.equal(isNewerRoomSnapshot(room(3, 0), 2, 0), true);
    assert.equal(isNewerRoomSnapshot(room(3, 2), 3, 1), true);
    assert.equal(isNewerRoomSnapshot(room(5, 1), 4, 2), false);
    assert.equal(isNewerRoomSnapshot(room(2, 5), 3, 4), false);
    assert.equal(isNewerRoomSnapshot(room(3, 4), 3, 4), false);
    assert.equal(isNewerRoomSnapshot(room(7, -1), 3, 4), false);
    assert.equal(isNewerGameSnapshot({gameId: 'a', version: 2}, {gameId: 'a', version: 1}), true);
    assert.equal(isNewerGameSnapshot({gameId: 'a', version: 1}, {gameId: 'a', version: 2}), false);
    assert.equal(isNewerGameSnapshot({gameId: 'b', version: 9}, {gameId: 'a', version: 2}), false);
});

test('polling advances both versions, ignores duplicates/stale state, and stops on abort', async () => {
    const controller = new AbortController();
    const replies = [room(1), room(2), room(2), room(3, 1), room(4, 0), room(3, 2)];
    const delivered = [];
    handler = (_req, res) => {
        const next = replies.shift();
        assert.ok(next);
        json(res, 200, next);
    };
    try {
        await withDeadline(pollRoom(CODE, TOKEN, 1, 0, snapshot => {
            delivered.push([snapshot.roomVersion, snapshot.game?.version ?? 0]);
            if (delivered.length === 3) controller.abort();
        }, controller.signal));
    } finally { controller.abort(); }
    assert.deepEqual(delivered, [[2, 0], [3, 1], [3, 2]]);
    assert.deepEqual(requests.map(entry => entry.url.split('?')[1]),
        ['rv=1&gv=0', 'rv=1&gv=0', 'rv=2&gv=0', 'rv=2&gv=0', 'rv=3&gv=1', 'rv=3&gv=1']);
    assert.ok(requests.every(entry => entry.method === 'GET'
        && entry.headers.authorization === 'Bearer ' + TOKEN && !entry.url.includes(TOKEN)));
});

test('polling retries transient read failures with backoff and respects Retry-After', async () => {
    const controller = new AbortController();
    const times = [];
    handler = (_req, res) => {
        times.push(performance.now());
        if (times.length === 1) json(res, 503, {errorCode: 'INTERNAL_ERROR'});
        else if (times.length === 2) json(res, 429, {errorCode: 'RATE_LIMITED'}, {'Retry-After': '1'});
        else json(res, 200, room(2));
    };
    try {
        await withDeadline(pollRoom(CODE, TOKEN, 1, 0, next => {
            assert.equal(next.roomVersion, 2);
            controller.abort();
        }, controller.signal));
    } finally { controller.abort(); }
    assert.equal(requests.length, 3);
    assert.ok(times[1] - times[0] >= 200, 'first retry must back off');
    assert.ok(times[2] - times[1] >= 950, 'rate-limit delay must be respected');
});

test('polling rejects permanent auth errors and foreign room snapshots without callback', async () => {
    const controller = new AbortController();
    handler = (_req, res) => json(res, 401, {errorCode: 'UNAUTHORIZED', snapshot: null});
    await assert.rejects(pollRoom(CODE, TOKEN, 1, 0, () => assert.fail('Unexpected callback'),
        controller.signal), error => error.status === 401);
    assert.equal(requests.length, 1);
    handler = (_req, res) => json(res, 200, room(2, null, {code: 'XYZ999'}));
    await assert.rejects(pollRoom(CODE, TOKEN, 1, 0, () => assert.fail('Foreign room'),
        controller.signal), error => error.errorCode === 'INVALID_RESPONSE');
    assert.equal(requests.length, 2);
});

test('polling validates the optional lobby lock and preserves boolean values', async () => {
    for (const lobbyLocked of [true, false]) {
        const controller = new AbortController();
        handler = (_req, res) => json(res, 200, room(2, null, {lobbyLocked}));
        await withDeadline(pollRoom(CODE, TOKEN, 1, 0, snapshot => {
            assert.equal(snapshot.lobbyLocked, lobbyLocked);
            controller.abort();
        }, controller.signal));
    }
    for (const lobbyLocked of [null, 'false', 0, {}]) {
        const controller = new AbortController();
        handler = (_req, res) => json(res, 200, room(2, null, {lobbyLocked}));
        await assert.rejects(pollRoom(CODE, TOKEN, 1, 0, () => assert.fail('Malformed lock accepted'),
            controller.signal), error => error.errorCode === 'INVALID_RESPONSE');
    }
});

test('aborting an in-flight poll releases the HTTP request and prevents rendering', async () => {
    const started = latch();
    const disconnected = latch();
    const controller = new AbortController();
    handler = (_req, res) => {
        res.on('close', disconnected.complete);
        started.complete();
        // No reply: the browser is waiting on a long poll.
    };
    const polling = pollRoom(CODE, TOKEN, 1, 0, () => assert.fail('Unexpected callback'), controller.signal);
    try {
        await withDeadline(started.promise);
        controller.abort();
        await withDeadline(polling);
        await withDeadline(disconnected.promise);
    } finally { controller.abort(); }
    assert.equal(requests.length, 1);
});

test('abort during rate-limit delay cancels the retry; already-aborted requests do not start', async () => {
    const received = latch();
    const controller = new AbortController();
    handler = (_req, res) => {
        json(res, 429, {errorCode: 'RATE_LIMITED'}, {'Retry-After': '120'});
        received.complete();
    };
    const polling = pollRoom(CODE, TOKEN, 1, 0, () => assert.fail('Unexpected callback'), controller.signal);
    try {
        await withDeadline(received.promise);
        // Allow the actual HTTP response to be consumed and the backoff to begin.
        await new Promise(resolve => setTimeout(resolve, 50));
        controller.abort();
        await withDeadline(polling);
    } finally { controller.abort(); }
    await assert.rejects(request('/api/profile', 'GET', null, TOKEN, {signal: controller.signal}),
        error => error.name === 'AbortError');
    await pollRoom(CODE, TOKEN, 1, 0, () => assert.fail('Unexpected callback'), controller.signal);
    assert.equal(requests.length, 1);
});

test('a consumer failure is not mistaken for a transient network failure', async () => {
    handler = (_req, res) => json(res, 200, room(2));
    const controller = new AbortController();
    const failure = new Error('Render failed');
    await assert.rejects(pollRoom(CODE, TOKEN, 1, 0, () => { throw failure; }, controller.signal),
        error => error === failure);
    assert.equal(requests.length, 1);
});

test('a dropped read connection recovers without repeating any mutation', async () => {
    const controller = new AbortController();
    handler = (_req, res) => {
        if (requests.length === 1) res.destroy();
        else json(res, 200, room(2));
    };
    try {
        await withDeadline(pollRoom(CODE, TOKEN, 1, 0, snapshot => {
            assert.equal(snapshot.roomVersion, 2);
            controller.abort();
        }, controller.signal));
    } finally { controller.abort(); }
    assert.equal(requests.length, 2);
    assert.ok(requests.every(entry => entry.method === 'GET'));
});

test('two rooms poll concurrently with independent bearer tokens and cursors', async () => {
    const secondCode = 'XYZ789';
    const secondToken = 'test-other-seat-token-000000000000000000';
    const a = new AbortController();
    const b = new AbortController();
    const seen = [];
    const bothArrived = latch();
    handler = async (entry, res) => {
        if (requests.length === 2) bothArrived.complete();
        await bothArrived.promise;
        if (entry.url.includes(CODE)) {
            assert.equal(entry.url, '/api/rooms/' + CODE + '/events?rv=3&gv=0');
            assert.equal(entry.headers.authorization, 'Bearer ' + TOKEN);
            json(res, 200, room(4));
        } else {
            assert.equal(entry.url, '/api/rooms/' + secondCode + '/events?rv=7&gv=2');
            assert.equal(entry.headers.authorization, 'Bearer ' + secondToken);
            json(res, 200, room(8, 3, {code: secondCode}));
        }
    };
    try {
        await withDeadline(Promise.all([
            pollRoom(CODE, TOKEN, 3, 0, snapshot => {
                seen.push([snapshot.code, snapshot.roomVersion]); a.abort();
            }, a.signal),
            pollRoom(secondCode, secondToken, 7, 2, snapshot => {
                seen.push([snapshot.code, snapshot.roomVersion]); b.abort();
            }, b.signal)
        ]));
    } finally { a.abort(); b.abort(); bothArrived.complete(); }
    assert.deepEqual(seen.sort(), [[CODE, 4], [secondCode, 8]]);
    assert.equal(requests.length, 2);
});

test('plain HTTP on public origins is rejected before sending credentials', async () => {
    Object.defineProperty(globalThis, 'location', {configurable: true, value: {origin: 'http://public.example'}});
    await assert.rejects(request('/api/profile', 'GET', null, TOKEN), /HTTPS/);
    assert.equal(requests.length, 0);
});

test('204 long poll is unchanged and resumes without losing the cursor', async () => {
    let calls = 0;
    handler = (_req, res) => {
        if (++calls === 1) { res.writeHead(204); res.end(); }
        else json(res, 200, room(3));
    };
    const controller = new AbortController();
    const seen = [];
    await pollRoom(CODE, TOKEN, 2, 0, snapshot => { seen.push(snapshot); controller.abort(); }, controller.signal);
    assert.equal(calls, 2);
    assert.equal(requests[0].url, requests[1].url);
    assert.deepEqual(seen.map(value => value.roomVersion), [3]);
});

test('consumer rejection does not advance long-poll cursor', async () => {
    let calls = 0;
    const controller = new AbortController();
    handler = (_req, res) => json(res, 200, room(++calls === 1 ? 9 : 3));
    const seen = [];
    await pollRoom(CODE, TOKEN, 2, 0, value => {
        seen.push(value.roomVersion);
        if (value.roomVersion === 9) return false;
        controller.abort();
    }, controller.signal);
    assert.deepEqual(seen, [9, 3]);
    assert.equal(requests[0].url, requests[1].url);
});

const replayGameId = '00000000-0000-4000-8000-000000000099';
function replaySnapshot(version=2) {
    const players = ['RED','BLUE'].map((color,i)=>({profileId:
        '00000000-0000-4000-8000-00000000000'+(i+1),name:color,color,kind:'HUMAN',
        avatarId:'default',tokenStyle:'default',finishedTokens:0}));
    return {gameId:replayGameId,version,difficulty:'EASY',players,
        cells:[{pathId:'RED_COMMON',index:0,type:'START',owner:'RED',questionDifficulty:null,
            x:0,y:0,w:0.1,h:0.1}],
        tokens:players.flatMap((p,i)=>Array.from({length:4},(_,j)=>({tokenId:i*4+j+1,
            owner:p.color,state:'CASTLE',pathId:null,index:null,x:0.2,y:0.2}))),
        activePlayer:'RED',phase:'WAITING_FOR_ROLL',roll:null,legalMoves:[],
        allowedCommands:['ROLL','PAUSE'],pending:null,lastAnswer:null,lastAnswerEventId:null,
        ranking:[],paused:false,abandoned:false,elapsedMillis:100,notice:'',
        startedAt:'2026-01-01T00:00:00Z'};
}
test('replay requests one read-only frame with the seat bearer and validates its identity', async () => {
    handler = (_req,res) => json(res,200,{gameId:replayGameId,version:5,index:2,frameCount:6,
        frames:[replaySnapshot()]});
    const page = await replayFrame(CODE,TOKEN,2);
    assert.equal(page.frames[0].version,2);
    assert.equal(requests[0].url,'/api/rooms/'+CODE+'/replay?index=2');
    assert.equal(requests[0].method,'GET');
    assert.equal(requests[0].headers.authorization,'Bearer '+TOKEN);
    assert.equal(requests[0].body,null);
    await assert.rejects(replayFrame(CODE,null,2),TypeError);
    await assert.rejects(replayFrame(CODE,TOKEN,-1),TypeError);
    assert.equal(requests.length,1);
    await assert.rejects(replayFrame(CODE,TOKEN,3),error=>error.errorCode==='INVALID_RESPONSE');
    handler = (_req,res) => json(res,403,{errorCode:'UNAUTHORIZED'});
    await assert.rejects(replayFrame(CODE,TOKEN,2),error=>error.status===403);
    assert.equal(requests.length,3);
});

test('replay rejects malformed envelopes and incomplete or invalid nested snapshots', async () => {
    const envelope = () => ({gameId:replayGameId,version:5,index:2,frameCount:6,frames:[replaySnapshot()]});
    const malformed = [
        p=>{p.gameId='';p.frames[0].gameId='';},
        p=>{p.gameId='not-a-uuid';p.frames[0].gameId=p.gameId;},
        p=>{p.frames[0]={gameId:replayGameId,version:2};},
        p=>{delete p.frames[0].players;},
        p=>{p.frames[0].players[0].profileId='';},
        p=>{p.frames[0].cells[0].w=0;},
        p=>{p.frames[0].tokens[0].owner='GREEN';},
        p=>{p.frames[0].tokens.pop();},
        p=>{p.frames[0].tokens[0].pathId='incorrect';},
        p=>{p.frames[0].legalMoves=[{tokenId:1,destinationState:'HOME_PATH',path:[null],destination:null}];},
        p=>{p.frames[0].roll={regular:7,kind:'NORMAL',multiplier:null,commonSteps:7,homeSteps:7};},
        p=>{p.frames[0].lastAnswer={questionId:1,correct:true,correctIndex:0,selectedIndex:1,movementDelta:1};},
        p=>{p.frames[0].pending={eventId:replayGameId,actor:'RED',type:'QUESTION',requiresAck:false,
            question:null,opponents:[],eligibleTokenIds:[]};},
        p=>{p.frames[0].startedAt='not-a-date';},
        p=>{p.frames[0].allowedCommands=['UNKNOWN'];},
        p=>{p.frameCount=7;},
        p=>{p.frames.push(replaySnapshot());}
    ];
    for (const corrupt of malformed) {
        const page=envelope();corrupt(page);
        handler=(_req,res)=>json(res,200,page);
        await assert.rejects(replayFrame(CODE,TOKEN,2),e=>e instanceof ApiError&&e.errorCode==='INVALID_RESPONSE');
    }
    handler=(_req,res)=>json(res,200,envelope());
    assert.deepEqual(await replayFrame(CODE,TOKEN,2),envelope());
});


test('cancelled replay cannot return a late frame even if the transport ignores abort', async () => {
    const controller = new AbortController();
    let resolveResponse;
    let calls = 0;
    const transport = () => {
        calls++;
        return new Promise(resolve => { resolveResponse = resolve; });
    };
    const pending = replayFrame(CODE, TOKEN, 2, {signal: controller.signal}, transport);
    controller.abort();
    resolveResponse({gameId: replayGameId, version: 5, index: 2, frameCount: 6,
        frames: [replaySnapshot()]});
    await assert.rejects(pending, {name: 'AbortError'});
    await assert.rejects(replayFrame(CODE, TOKEN, 2, {signal: controller.signal}, transport),
        {name: 'AbortError'});
    assert.equal(calls, 1);
});

function presentationFrame() {
    const game = replaySnapshot();
    game.lastRoll = {eventId:replayGameId, version:1, actor:'BLUE', commandType:'OPPONENT_ROLL',
        diceDifficulty:'EASY', roll:{regular:6, multiplier:null, kind:'NORMAL', commonSteps:6, homeSteps:6}};
    game.saveStatus = {gameId:game.gameId, version:game.version, state:'PENDING'};
    return game;
}

test('replay validates authoritative last roll and exact save receipt without inferring from phase', async () => {
    const page = () => ({gameId:replayGameId,version:5,index:2,frameCount:6,frames:[presentationFrame()]});
    for (const state of ['PENDING','ERROR','SUCCESS']) {
        const valid = page(); valid.frames[0].saveStatus.state = state;
        handler = (_req,res) => json(res,200,valid);
        assert.deepEqual(await replayFrame(CODE,TOKEN,2),valid);
    }
    for (const mutate of [
        g=>delete g.saveStatus,
        g=>g.lastRoll.version=0, g=>g.lastRoll.version=3,
        g=>g.lastRoll.eventId='invalid', g=>g.lastRoll.actor='GREEN',
        g=>g.lastRoll.diceDifficulty='MEDIUM', g=>g.lastRoll.commandType='ACK',
        g=>g.lastRoll.roll.multiplier=1, g=>g.lastRoll.roll.homeSteps=5,
        g=>g.lastRoll.roll.commonSteps=5, g=>g.lastRoll.unknown=true,
        g=>g.saveStatus.internalPath='/private',
        g=>g.saveStatus.version=1, g=>g.saveStatus.state='SAVED',
        g=>g.saveStatus.gameId='00000000-0000-4000-8000-000000000001'
    ]) {
        const invalid = page(); mutate(invalid.frames[0]);
        handler = (_req,res) => json(res,200,invalid);
        await assert.rejects(replayFrame(CODE,TOKEN,2),e=>e.errorCode==='INVALID_RESPONSE');
    }
    const special = page();
    special.frames[0].lastRoll = {...special.frames[0].lastRoll, commandType:'SPECIAL_ROLL',
        roll:{regular:4,multiplier:6,kind:'SPECIAL',homeSteps:4,commonSteps:20}};
    handler = (_req,res) => json(res,200,special);
    assert.deepEqual(await replayFrame(CODE,TOKEN,2),special);
    const boost = page();
    boost.frames[0].difficulty = 'MEDIUM';
    boost.frames[0].lastRoll = {...boost.frames[0].lastRoll, commandType:'ROLL', diceDifficulty:'MEDIUM',
        roll:{regular:4,multiplier:3,kind:'NORMAL',homeSteps:4,commonSteps:8}};
    handler = (_req,res) => json(res,200,boost);
    assert.deepEqual(await replayFrame(CODE,TOKEN,2),boost);
    boost.frames[0].lastRoll.roll.multiplier=4;
    boost.frames[0].lastRoll.roll.commonSteps=12;
    await assert.rejects(replayFrame(CODE,TOKEN,2),e=>e.errorCode==='INVALID_RESPONSE');
});

test('room polling and direct requests reject stale or conflicting save receipts', async () => {
    const snapshot = room(4,2,{game:presentationFrame()});
    const invalid = structuredClone(snapshot);
    invalid.game.saveStatus.version = 1;
    assert.equal(isNewerRoomSnapshot(invalid,3,2),false);
    assert.equal(isNewerGameSnapshot(invalid.game,{gameId:replayGameId,version:1}),false);
    handler = (_req,res) => json(res,200,invalid);
    await assert.rejects(request('/api/rooms/'+CODE,'GET',null,TOKEN),e=>e.errorCode==='INVALID_RESPONSE');
    const controller = new AbortController();
    await assert.rejects(pollRoom(CODE,TOKEN,3,2,()=>assert.fail('invalid receipt delivered'),
        controller.signal),e=>e.errorCode==='INVALID_RESPONSE');
    handler = (_req,res) => json(res,409,{errorCode:'VERSION_CONFLICT',snapshot:invalid.game});
    await assert.rejects(request('/api/rooms/'+CODE+'/commands','POST',{},TOKEN),
        e=>e.errorCode==='INVALID_RESPONSE' && e.snapshot===null);
    snapshot.game.saveStatus.state='SUCCESS';
    handler = (_req,res) => json(res,200,snapshot);
    const recovered = await request('/api/rooms/'+CODE+'/reconnect','POST',{},TOKEN);
    assert.equal(recovered.game.saveStatus.state,'SUCCESS');
    assert.equal(isNewerRoomSnapshot(recovered,3,2),true);
    assert.equal(isNewerRoomSnapshot(recovered,4,2),false);
});

test('transient poll recovery requires a validated and accepted frame, including unchanged versions',async()=>{
    const controller=new AbortController(), events=[];
    let count=0;
    handler=(_req,res)=>{
        switch(++count){
            case 1:case 2:return json(res,503,{errorCode:'INTERNAL_ERROR'});
            case 3:res.writeHead(204);return res.end();
            case 4:return json(res,200,room(2,1));
            default:return json(res,200,room(3,1));
        }
    };
    await withDeadline(pollRoom(CODE,TOKEN,3,1,next=>{
        events.push(next.roomVersion);return count>=6;
    },controller.signal,online=>{events.push(online);if(online)controller.abort();}),6000);
    assert.deepEqual(events,[false,3,3,true]);
});

test('aborting during a transient outage cancels retries without recovery',async()=>{
    const controller=new AbortController(), states=[];
    handler=(_req,res)=>res.destroy();
    await withDeadline(pollRoom(CODE,TOKEN,1,0,()=>assert.fail(),controller.signal,
        online=>{states.push(online);controller.abort();}));
    assert.deepEqual(states,[false]);assert.equal(requests.length,1);
});

test('poll timeouts report disconnection and recover once without resending a mutation',async t=>{
    const timer=globalThis.setTimeout;
    t.mock.method(globalThis,'setTimeout',(fn,ms,...args)=>timer(fn,ms===25000?120:ms,...args));
    const controller=new AbortController(),states=[];
    handler=(req,res)=>{if(requests.length>1)json(res,200,room(5,2));};
    try{
        await withDeadline(pollRoom(CODE,TOKEN,4,2,()=>true,controller.signal,online=>{
            states.push(online);if(online)controller.abort();
        }));
        assert.deepEqual(states,[false,true]);assert.equal(requests.length,2);
        assert.ok(requests.every(req=>req.method==='GET'));
    }finally{controller.abort();}
});
