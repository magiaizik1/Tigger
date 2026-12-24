// Authoritative browser game and application navigation. No game rules are duplicated here.
import * as apiDefault from './api.js';
import {mountLobby} from './lobby.js';
import {loadAccessProfile, saveAccessProfile, applyAccessProfile, mountAccessibility,
    onAccessibleSnapshot, stopAccessibleFeedback} from './accessibility.js';

const SEAT_KEY = 'tigger.roomSeat.v1';
const PROFILE_KEY = 'tigger.profileSession.v1';
const terminal = snapshot => snapshot.abandoned || snapshot.phase === 'GAME_FINISHED';
let activeGame;
const validVersion = value => Number.isSafeInteger(value) && value >= 0;
const strings = list => Array.isArray(list) && list.every(item => typeof item === 'string');
const objects = list => Array.isArray(list) && list.every(item => item && typeof item === 'object' && !Array.isArray(item));
function validGame(value) {
    return value && typeof value.gameId === 'string' && value.gameId && validVersion(value.version)
        && ['EASY','MEDIUM','HARD'].includes(value.difficulty) && typeof value.phase === 'string'
        && objects(value.players) && value.players.every(p => typeof p.name === 'string' && typeof p.color === 'string')
        && objects(value.cells) && objects(value.tokens) && objects(value.legalMoves)
        && value.legalMoves.every(m => Number.isInteger(m.tokenId))
        && strings(value.allowedCommands) && strings(value.ranking)
        && typeof value.paused === 'boolean' && typeof value.abandoned === 'boolean'
        && validVersion(value.elapsedMillis) && (value.lastAnswer == null) === (value.lastAnswerEventId == null)
        && (value.pending == null || (typeof value.pending.eventId === 'string'
            && typeof value.pending.requiresAck === 'boolean' && typeof value.pending.actor === 'string'
            && strings(value.pending.opponents) && Array.isArray(value.pending.eligibleTokenIds)
            && (value.pending.question == null || (Number.isInteger(value.pending.question.id)
                && typeof value.pending.question.text === 'string' && strings(value.pending.question.options)
                && value.pending.question.options.length === 4))));
}
function validRoom(value, code) {
    return value && value.code === code && validVersion(value.roomVersion) && value.started === true
        && validGame(value.game) && strings(value.pauseVotes) && objects(value.recentEvents);
}

function element(doc, tag, text, className) {
    const node = doc.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (className) node.className = className;
    return node;
}
function button(doc, title, action, disabled = false, key = title) {
    const node = element(doc, 'button', title);
    node.type = 'button'; node.dataset.focusKey = key; node.disabled = disabled;
    node.addEventListener('click', action); return node;
}
function uuid() {
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64; bytes[8] = (bytes[8] & 63) | 128;
    const hex = Array.from(bytes, n => n.toString(16).padStart(2, '0')).join('');
    return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join('-');
}
function storageGet(key) { try { return JSON.parse(sessionStorage.getItem(key)); } catch { return null; } }
function storageSet(key, value) { try { sessionStorage.setItem(key, JSON.stringify(value)); } catch { /* Session remains in memory. */ } }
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
    let questionPanelId = null;
    let tutorLife;
    let feedbackEventId = null;
    let activeQuestionOccurrence = null;
    let lastBoardVersion = -1;
    const code = roomReceipt.code, token = roomReceipt.token, color = roomReceipt.color;
    const base = '/api/rooms/' + code;
    const frame = element(doc, 'section', undefined, 'game-screen');
    const header = element(doc, 'header', undefined, 'game-header');
    const heading = element(doc, 'h2', 'Room ' + code);
    const state = element(doc, 'p', '', 'game-status'); state.setAttribute('role', 'status');
    const timer = element(doc, 'span', '', 'game-timer');
    const feedback = element(doc, 'p', '', 'game-notice'); feedback.setAttribute('aria-live', 'polite');
    const setup = element(doc, 'div', undefined, 'game-toolbar');
    const reconnect = button(doc, 'Reconnect', () => roomAction('reconnect'), false, 'reconnect'); reconnect.hidden = true;
    const save = button(doc, 'Save game', () => roomAction('save'), false, 'save');
    const pause = button(doc, 'Pause', () => roomAction('pause', {pause:!game.paused && !room.pauseVotes?.includes(color)}), false, 'pause');
    const leave = button(doc, 'Leave game', async () => {
        if (!terminal(game) && !globalThis.confirm('Leave this game? You can reconnect to your saved seat.')) return;
        await roomAction('leave', {}, true);
    }, false, 'leave');
    setup.append(save, pause, reconnect, leave);
    header.append(heading, state, timer, setup, feedback);
    const body = element(doc, 'div', undefined, 'game-layout');
    const boardWrap = element(doc, 'div', undefined, 'board-scroll');
    boardWrap.setAttribute('aria-label', 'Game board'); boardWrap.dataset.accessBoardScroll = ''; boardWrap.tabIndex = 0;
    const board = element(doc, 'div', undefined, 'tigger-board'); board.dataset.accessBoard = ''; boardWrap.append(board);
    const sidebar = element(doc, 'aside', undefined, 'game-sidebar');
    const dice = element(doc, 'div', undefined, 'dice-panel');
    const actions = element(doc, 'div', undefined, 'game-actions');
    const learning = element(doc, 'div', undefined, 'game-learning');
    const report = element(doc, 'div', undefined, 'game-report');
    sidebar.append(dice, actions, learning, report);
    body.append(boardWrap, sidebar);
    frame.append(header, body); root.replaceChildren(frame);
    applyAccessProfile(root, profile, game.gameId);

    const alive = () => !life.signal.aborted;
    function say(message) { if (alive()) feedback.textContent = message; }
    function can(type) {
        const actor = game.pending?.actor ?? game.activePlayer;
        return alive() && connected && !waiting && !terminal(game) && !game.paused
            && actor === color && game.allowedCommands.includes(type);
    }
    function acceptGame(next, events = []) {
        if (!validGame(next) || !objects(events) || next.gameId !== game.gameId || next.version < game.version) return false;
        game = next;
        onAccessibleSnapshot(game, events);
        draw(); return true;
    }
    function acceptRoom(next, events = next?.recentEvents ?? []) {
        if (!validRoom(next, code) || !objects(events) || next.roomVersion < room.roomVersion || next.game.gameId !== game.gameId) return false;
        if (next.game.version < game.version) return false;
        room = next; return acceptGame(next.game, events);
    }
    async function roomAction(action, data = {}, close = false) {
        if (waiting || !alive()) return;
        waiting = true; draw();
        try {
            const response = await api.request(base + '/' + action, 'POST', data, token, {signal:life.signal});
            if (!alive()) return;
            if (close) { if (terminal(game)) storageRemove(SEAT_KEY); destroy(); options.onLeave?.(); return; }
            if (response) acceptRoom(response);
            if (action === 'save') say('Game saved.');
            if (action === 'reconnect') { connected = true; startPoll(); say('Reconnected.'); }
        } catch(error) { if (alive()) say(error.message || 'Request failed.'); }
        finally { if (alive()) {waiting = false; draw();} }
    }
    async function dispatch(type, value = null, targetColor = null) {
        if (!can(type)) return false;
        waiting = true; draw();
        try {
            const result = await api.request(base + '/commands','POST',{
                commandId:uuid(), expectedVersion:game.version, actor:color, type, value, targetColor
            },token,{signal:life.signal});
            if (alive() && result?.snapshot) acceptGame(result.snapshot,result.events);
            return result?.accepted === true;
        } catch(error) {
            if (alive()) {
                if (error.snapshot) acceptGame(error.snapshot);
                say(error.message || 'Action failed.');
            }
            return false;
        } finally { if (alive()) {waiting=false;draw();} }
    }
    function draw() {
        if (!alive()) return;
        const focus = doc.activeElement;
        const key = frame.contains(focus) ? focus?.dataset.focusKey : null;
        const actorColor = game.pending?.actor ?? game.activePlayer;
        const player = game.players.find(p => p.color === actorColor);
        const seconds = Math.floor(game.elapsedMillis/1000);
        const statusText = terminal(game) ? (game.abandoned ? 'Game abandoned.' : 'Game finished.')
            : (game.paused ? 'Paused · ' : '') + (player ? player.name + ' (' + player.color + ') · ' : '')
              + game.difficulty;
        if (state.textContent !== statusText) state.textContent = statusText;
        const timeText = Math.floor(seconds/60) + ':' + String(seconds%60).padStart(2,'0');
        if (timer.textContent !== timeText) timer.textContent = timeText;
        save.disabled = waiting || !connected;
        leave.disabled = waiting;
        pause.disabled = waiting || !connected || terminal(game);
        pause.textContent = room.pauseVotes?.includes(color) ? 'Vote to resume' : game.paused ? 'Ready to resume' : 'Vote to pause';
        reconnect.hidden = connected; reconnect.disabled = waiting;
        actions.replaceChildren();
        if (terminal(game)) {
            const ranking = element(doc,'ol');
            for (const rank of game.ranking) {
                const winner=game.players.find(p=>p.color===rank);
                ranking.append(element(doc,'li',winner ? winner.name+' ('+rank+')' : rank));
            }
            actions.append(element(doc,'h3','Final ranking'),ranking,
                button(doc,'View learning report',showReport,waiting,'report'));
        } else if (game.paused) {
            actions.append(element(doc,'p','Waiting for the players to resume.'));
        } else if (actorColor !== color) {
            actions.append(element(doc,'p','Waiting for '+(player?.name??'the active player')+'.'));
        } else {
            for (const [type,label] of [['ROLL','Roll the dice'],['SPECIAL_ROLL','Roll the special dice'],
                ['OPPONENT_ROLL','Roll for opponent'],['ACK','Continue']]) {
                if (game.allowedCommands.includes(type)) actions.append(button(doc,label,()=>dispatch(type),!can(type),type));
            }
            if (game.allowedCommands.includes('SELECT_TOKEN')) {
                actions.append(element(doc,'p','Choose a highlighted token or its numbered button.'));
                for (const move of game.legalMoves) actions.append(button(doc,'Token '+move.tokenId,
                    ()=>dispatch('SELECT_TOKEN',move.tokenId),!can('SELECT_TOKEN'),'token-'+move.tokenId));
            }
            if (game.allowedCommands.includes('SELECT_OPPONENT')) {
                for (const opponent of game.pending?.opponents??[]) actions.append(button(doc,'Choose '+opponent,
                    ()=>dispatch('SELECT_OPPONENT',null,opponent),!can('SELECT_OPPONENT'),'opponent-'+opponent));
            }
            if (game.allowedCommands.includes('SELECT_OPPONENT_TOKEN')) {
                for (const id of game.pending?.eligibleTokenIds??[]) actions.append(button(doc,'Opponent token '+id,
                    ()=>dispatch('SELECT_OPPONENT_TOKEN',id),!can('SELECT_OPPONENT_TOKEN'),'opponent-token-'+id));
            }
        }
        if (modules && lastBoardVersion !== game.version) {
            lastBoardVersion = game.version;
            modules.board.renderBoard(board,game,profile,id => {
                if (can('SELECT_TOKEN') && game.legalMoves.some(move=>move.tokenId===id)) dispatch('SELECT_TOKEN',id);
                else if(can('SELECT_OPPONENT_TOKEN') && game.pending?.eligibleTokenIds.includes(id)) dispatch('SELECT_OPPONENT_TOKEN',id);
            });
            modules.board.renderDice(dice,game.roll,profile.reducedMotion);
        } else if (!modules && moduleError) board.textContent = 'Board components could not be loaded.';
        if (modules) drawQuestion();
        if (key && !focus?.isConnected) {
            [...frame.querySelectorAll('[data-focus-key]')].find(node=>node.dataset.focusKey===key && !node.disabled)?.focus();
        }
    }
    function drawQuestion() {
        const question=game.pending?.question;
        const answered=game.lastAnswer;
        if (question && !game.pending.requiresAck) {
            activeQuestionOccurrence = game.pending.eventId;
            feedbackEventId = null;
        }
        const matchingAnswer = game.pending?.requiresAck && answered && game.lastAnswerEventId
            && (game.pending.type==='QUESTION' || game.pending.eventId===activeQuestionOccurrence);
        if (matchingAnswer) feedbackEventId = game.lastAnswerEventId;
        else feedbackEventId = null;
        const isFeedback = matchingAnswer && feedbackEventId;
        const key = isFeedback ? game.lastAnswerEventId : question ? game.pending.eventId : null;
        if (key !== questionPanelId) {
            closeTutor();
            learning.replaceChildren(); questionPanelId = key;
            if (isFeedback) {
                const currentEvent = game.lastAnswerEventId;
                const ownsAnswer = game.pending?.actor === color || room.recentEvents?.some(e=>e.eventId===currentEvent && e.actor===color);
                modules.learning.renderAnswerFeedback(learning,answered,ownsAnswer ? ()=>showTutor(currentEvent) : undefined);
            } else if (question) modules.learning.renderQuestion(learning,question,index=>dispatch('ANSWER',index),profile);
        }
        if (question && !isFeedback) for(const control of learning.querySelectorAll('button,input,select')) control.disabled=!can('ANSWER');
    }
    function closeTutor(){if(tutorLife){tutorLife.abort();tutorLife=undefined;report.replaceChildren();}}
    function showTutor(eventId) {
        if (!game.lastAnswer || game.lastAnswerEventId!==eventId || !game.pending?.requiresAck || feedbackEventId!==eventId) return;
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
    async function showReport() {
        try {
            const value=await api.request(base+'/learning-report','GET',null,token,{signal:life.signal});
            if (alive()&&modules) modules.learning.renderLearningReport(report,value,options.onPractice??(()=>{}));
        } catch(error) { if(alive())say(error.message); }
    }
    let polling;
    function startPoll() {
        polling?.abort(); polling=new AbortController();
        const current=polling;
        life.signal.addEventListener('abort',()=>current.abort(),{once:true});
        api.pollRoom(code,token,room.roomVersion,game.version,next=>acceptRoom(next),current.signal)
            .catch(error=>{if(alive()&&!current.signal.aborted){connected=false;say(error.message||'Connection lost.');draw();}});
    }
    function destroy() {
        closeTutor();life.abort();polling?.abort();stopAccessibleFeedback();
        if(activeGame===handle)activeGame=undefined;frame.remove();
    }
    const handle={root,dispatch,acceptRoom,destroy,setAccessProfile(next){profile=next;lastBoardVersion=-1;questionPanelId=null;
        applyAccessProfile(root,profile,game.gameId);draw();}};
    activeGame=handle;
    Promise.all([import('./board.js'),import('./learning.js')]).then(([board,learning])=>{
        if(alive()){modules={board,learning};draw();}
    }).catch(()=>{if(alive()){moduleError=true;draw();}});
    onAccessibleSnapshot(game,room.recentEvents);draw();startPoll();
    return handle;
}

// Single-page shell. Profile, tournament, practice and tutorial UI are provided
// by the respective modules; this file only connects their callbacks.
async function startApp(shell) {
    const doc=shell.ownerDocument;
    const root=shell.querySelector('#screen'), message=shell.querySelector('#app-message');
    const accessHost=shell.querySelector('#access-settings');
    const api=apiDefault;
    let profile=storageGet(PROFILE_KEY), screen, gameReceipt, access, navEpoch=0;
    let settings, extras, profileEpoch=0;
    const say=text=>{message.textContent=text;};
    const stop=()=>{screen?.destroy?.();screen=undefined;stopAccessibleFeedback();};
    const profileApi={...api,request:(path,method='GET',body=null,token=null,options={})=>
        api.request(path,method,body,token??(path==='/api/profile/register'?null:profile?.token??null),options)};
    if(profile?.token){
        try {profile={token:profile.token,profile:await api.request('/api/profile','GET',null,profile.token)};}
        catch {profile=null;storageRemove(PROFILE_KEY);}
    } else profile=null;
    access=loadAccessProfile(profile?.profile?.profileId??null);
    function refreshAccess(){
        shell.dataset.highContrast=String(access.highContrast);
        shell.style.setProperty('--shell-text-size',String(access.textPercent)+'%');
        settings?.();accessHost.replaceChildren();
        settings=mountAccessibility(accessHost,access,next=>{
            if(!saveAccessProfile(next,profile?.profile?.profileId??null)){say('Could not save accessibility settings.');return;}
            access=next;
            shell.dataset.highContrast=String(access.highContrast);
            shell.style.setProperty('--shell-text-size',String(access.textPercent)+'%');
            if(screen?.setAccessProfile)screen.setAccessProfile(access);
            else applyAccessProfile(root,access);
            closeSettings();
        });
    }
    function game(receipt){
        stop(); gameReceipt=receipt;
        screen=mountGame(root,receipt,api,access,{onLeave:()=>{gameReceipt=null;show('lobby');},
            onPractice:()=>show('practice')});
    }
    async function selectProfile(receipt){
        if(!receipt?.token)return;
        const selection=++profileEpoch, navigation=navEpoch;
        try{
            const verified=await api.request('/api/profile','GET',null,receipt.token);
            if(selection!==profileEpoch || navigation!==navEpoch)return;
            profile={profile:verified,token:receipt.token};storageSet(PROFILE_KEY,profile);
            access=loadAccessProfile(verified.profileId);refreshAccess();show('lobby');
        }catch(error){if(selection===profileEpoch && navigation===navEpoch)say(error.message);}
    }
    async function show(name){
        if(gameReceipt&&name!=='game'&&!globalThis.confirm('Return to the menu? You can reconnect from the lobby.'))return;
        const epoch=++navEpoch;profileEpoch++;stop();gameReceipt=null;root.replaceChildren();say('');
        shell.querySelectorAll('[data-screen]').forEach(node=>{if(node.dataset.screen===name)node.setAttribute('aria-current','page');else node.removeAttribute('aria-current');});
        applyAccessProfile(root,access);
        if(name==='lobby'){
            screen=mountLobby(root,api,game,{profileSession:profile,onProfileRequired:()=>show('profile')});return;
        }
        if(!profile&&name!=='profile'){show('profile');return;}
        try{
            extras??=await import('./extras.js');
            if(epoch!==navEpoch)return;
            if(name==='profile')screen=extras.mountProfile(root,profileApi,selectProfile);
            else if(name==='practice')screen=extras.mountPractice(root,profileApi,
                (sessionId,request)=>profileApi.request('/api/practice/'+sessionId+'/tutor','POST',request),()=>show('report'));
            else if(name==='tutorial')screen=extras.mountTutorial(root,profileApi,()=>show('lobby'));
            else if(name==='tournament')screen=extras.mountTournament(root,profileApi,receipt=>{
                if(receipt?.room?.started)game(receipt);
                else{show('lobby');screen?.acceptReceipt?.(receipt);}
            });
            else if(name==='report'){
                const learning=await import('./learning.js');
                const report=await profileApi.request('/api/profile/report');
                if(epoch===navEpoch)learning.renderLearningReport(root,report,()=>show('practice'));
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
    globalThis.addEventListener('pagehide',()=>{stop();settings?.();});
    refreshAccess();show('lobby');
}
if (typeof document !== 'undefined') {
    const shell=document.querySelector('[data-tigger-app]');
    if(shell)startApp(shell).catch(()=>{shell.querySelector('#app-message').textContent='Unable to start the application.';});
}
