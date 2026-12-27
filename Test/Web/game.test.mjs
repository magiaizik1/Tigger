import {test, beforeEach, afterEach} from 'node:test';
import assert from 'node:assert/strict';
import {mountGame, dispatchCommand, renderGame} from '../../src/Web/static/game.js';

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
    replaceChild(next, prior) {
        const index = this.children.indexOf(prior);
        if (index < 0) throw new Error('Not a child');
        this.children[index] = next; next.parentNode = this; prior.parentNode = undefined;
        return prior;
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
    contains(node) {return node===this || this.children.some(child=>child.contains(node));}
    focus(){this.ownerDocument.activeElement=this;}
    querySelectorAll(selector) {
        if(selector==='[data-focus-key]')return descendants(this).filter(n=>n.dataset.focusKey!==undefined);
        return descendants(this).filter(n=>selector.toUpperCase().split(',').includes(n.tagName));
    }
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
    doc.body = doc.createElement('body'); doc.activeElement=doc.body;
    return doc;
}

const access = {textPercent:100,boardPercent:100,colorMode:'STANDARD',highContrast:false,
    narration:false,sound:false,reducedMotion:true,keyboardHints:false,timingMode:'STANDARD'};
const RED={profileId:'p1',name:'Magi',color:'RED',kind:'HUMAN'};
const BLUE={profileId:'p2',name:'Roni',color:'BLUE',kind:'HUMAN'};
const game=(version=1,more={})=>({gameId:'game-1',version,difficulty:'EASY',players:[RED,BLUE],
    activePlayer:'RED',phase:'WAITING_FOR_ROLL',allowedCommands:['ROLL'],legalMoves:[],pending:null,
    cells:[],tokens:[],lastAnswer:null,lastAnswerEventId:null,ranking:[],paused:false,abandoned:false,elapsedMillis:0,...more});
const room=(version=1,more={})=>({code:'ABC123',roomVersion:version,started:true,game:game(version),
    pauseVotes:[],recentEvents:[],...more});
let root, handle, calls, poll, response;
function mount(snapshot=room(), options={}, overrides={}){
    const api={
        async request(path,method,body,token){calls.push({path,method,body,token});return response(path,body);},
        pollRoom(code,token,rv,gv,callback,signal){
            poll={code,token,rv,gv,callback,signal};
            return new Promise(resolve=>signal.addEventListener('abort',resolve,{once:true}));
        },...overrides
    };
    handle=mountGame(root,{code:'ABC123',token:'seat-token',color:'RED',room:snapshot},api,access,options);
    return handle;
}
beforeEach(()=>{
    const doc=makeDocument();root=doc.createElement('main');doc.body.append(root);calls=[];
    response=()=>({accepted:true,snapshot:game(2),events:[]});
});
afterEach(()=>{handle?.destroy();handle=undefined;});
test('profile verification distinguishes retryable failures from definitive revocation',async()=>{
    const {verifyProfile}=await import('../../src/Web/static/game.js');
    const profile={name:'Roni',profileId:'11111111-1111-1111-1111-111111111111',
        avatarId:'default',tokenStyle:'default',preferredTopics:[]};
    const receipt={profile,token:'session-A'};
    for(const error of [new TypeError('fetch'),{errorCode:'TIMEOUT'},{status:429},{status:503},
        {status:403,errorCode:'INVALID_RESPONSE'}]){
        assert.equal((await verifyProfile({request:async()=>{throw error;}},receipt)).state,'pending');
    }
    for(const status of [401,403]){
        const api={request:async()=>{throw {status,errorCode:'UNAUTHORIZED'};}};
        assert.equal((await verifyProfile(api,receipt)).state,'invalid');
    }
    for(const reply of [null,{}, {...profile,name:''},{...profile,profileId:'22222222-2222-2222-2222-222222222222'}])
        assert.equal((await verifyProfile({request:async()=>reply},receipt)).state,'pending');
    const verified=await verifyProfile({request:async(path,method,body,token)=>{
        assert.equal(path,'/api/profile');assert.equal(token,receipt.token);return profile;
    }},receipt);
    assert.deepEqual(verified,{state:'authenticated',receipt});
});

test('only authorized active actor can submit a command with current version and seat bearer',async()=>{
    mount();assert.equal(await dispatchCommand('ROLL'),true);
    assert.equal(calls.length,1);assert.equal(calls[0].token,'seat-token');
    assert.equal(calls[0].body.expectedVersion,1);assert.equal(calls[0].body.actor,'RED');
    assert.equal(calls[0].body.type,'ROLL');assert.match(calls[0].body.commandId,/^[a-f0-9-]{36}$/);
    assert.equal(await dispatchCommand('ANSWER',0),false);
    assert.equal(calls.length,1);
});
test('opponent turn and paused game cannot submit local moves',async()=>{
    mount(room(1,{game:game(1,{activePlayer:'BLUE'})}));
    assert.equal(await dispatchCommand('ROLL'),false);
    renderGame(root,room(2,{game:game(2,{paused:true})}));
    assert.equal(await dispatchCommand('ROLL'),false);assert.equal(calls.length,0);
});
test('stale poll and response cannot replace a newer game',async()=>{
    mount();assert.equal(poll.callback(room(3,{game:game(3,{activePlayer:'BLUE'})})),true);
    assert.equal(poll.callback(room(2)),false);
    assert.equal(await dispatchCommand('ROLL'),false);
    assert.match(root.textContent,/Roni/);
});
test('conflicted command applies the authoritative snapshot without retry',async()=>{
    mount();response=()=>{const error=new Error('State changed.');error.snapshot=game(2,{activePlayer:'BLUE'});throw error;};
    assert.equal(await dispatchCommand('ROLL'),false);
    assert.equal(calls.length,1);assert.match(root.textContent,/Roni/);
    assert.equal(await dispatchCommand('ROLL'),false);assert.equal(calls.length,1);
});
test('destroy aborts the polling connection and clears active dispatcher',async()=>{
    mount();handle.destroy();assert.equal(poll.signal.aborted,true);
    await assert.rejects(()=>dispatchCommand('ROLL'),/No active game/);
});

test('malformed higher versions do not poison the last valid snapshot',async()=>{
    mount();
    assert.equal(poll.callback(room(99,{game:game(99,{players:null})})),false);
    assert.equal(poll.callback(room(2,{game:game(2,{activePlayer:'BLUE'})})),true);
    assert.match(root.textContent,/Roni/);
    assert.equal(await dispatchCommand('ROLL'),false);
});
test('a delayed command response cannot replace a newer poll',async()=>{
    mount(); let resolve;
    response=()=>new Promise(r=>{resolve=r;});
    const command=dispatchCommand('ROLL');
    assert.equal(poll.callback(room(3,{game:game(3,{activePlayer:'BLUE'})})),true);
    resolve({accepted:true,snapshot:game(2),events:[]});
    assert.equal(await command,true);
    assert.match(root.textContent,/Roni/);
    assert.equal(await dispatchCommand('ROLL'),false);
});

test('malformed nested DTOs cannot advance the current version', async()=>{
    mount();
    for (const fields of [
        {cells:[{pathId:'COMMON', index:0, type:'NORMAL', x:0,y:0,w:2,h:0.1}]},
        {tokens:[{tokenId:1,owner:'RED',state:'COMMON_PATH',x:0.1,y:0.1}]},
        {lastAnswer:{questionId:1,selectedIndex:9,correctIndex:0,correct:false,movementDelta:-1},lastAnswerEventId:'event'},
        {pending:{eventId:'pending',actor:'RED',type:'QUESTION',requiresAck:false,opponents:[],eligibleTokenIds:[null]}},
    ]) assert.equal(poll.callback(room(99,{game:game(99,fields)})), false);
    assert.equal(poll.callback(room(99,{recentEvents:[{kind:'ANSWERED',eventId:'invalid'}]})), false);
    assert.equal(poll.callback(room(2)), true);
    await dispatchCommand('ROLL');
    assert.equal(calls[0].body.expectedVersion,2);
});
test('pending command rejects duplicate submission and restores focus', async()=>{
    mount(); let resolve;
    const roll=descendants(root).find(node=>node.dataset.focusKey==='ROLL');
    roll.focus();
    response=()=>new Promise(r=>{resolve=r;});
    const command=dispatchCommand('ROLL');
    assert.equal(await dispatchCommand('ROLL'),false);
    assert.equal(calls.length,1);
    resolve({accepted:true,snapshot:game(2),events:[]});
    await command;
    assert.equal(root.ownerDocument.activeElement.dataset.focusKey,'ROLL');
    assert.equal(root.ownerDocument.activeElement.isConnected,true);
});

test('invalid reconnect response keeps the existing poll and valid state', async()=>{
    mount();
    const original=poll;
    response=()=>room(99,{game:game(99,{players:null})});
    const reconnect=descendants(root).find(node=>node.dataset.focusKey==='reconnect');
    reconnect.emit('click');
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(original.signal.aborted,false);
    assert.equal(poll,original);
    assert.match(root.textContent,/Invalid reconnection response/);
    assert.equal(original.callback(room(2,{game:game(2,{activePlayer:'BLUE'})})),true);
    assert.match(root.textContent,/Roni/);
    assert.equal(await dispatchCommand('ROLL'),false);
});

test('valid reconnect replaces the poll and resets its version cursors', async()=>{
    mount(room(5));
    const original=poll;
    response=()=>room(6,{game:game(6,{activePlayer:'BLUE'})});
    descendants(root).find(node=>node.dataset.focusKey==='reconnect').emit('click');
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(original.signal.aborted,true);
    assert.notEqual(poll,original);
    assert.equal(poll.rv,6);
    assert.equal(poll.gv,6);
    assert.equal(original.callback(room(99)),false);
    assert.equal(poll.callback(room(7)),true);
    assert.match(root.textContent,/Magi/);
});

async function modulesReady() {
    for (let i=0; i<100; i++) {
        if (descendants(root).some(node=>node.className==='bonus-board')) return;
        await new Promise(resolve=>setTimeout(resolve,5));
    }
    assert.fail('Game modules failed to load');
}
const question = {id:7, topic:'REQUIREMENTS', difficulty:'EASY', text:'Which requirement?', options:['One','Two','Three','Four']};
const pendingQuestion = (eventId, requiresAck=false) => ({eventId,actor:'RED',type:'QUESTION',
    requiresAck,question:requiresAck?null:question,opponents:[],eligibleTokenIds:[]});
const answer = {questionId:7,selectedIndex:1,correctIndex:1,correct:true,movementDelta:2};

test('failed question rendering preserves confirmed feedback, tutor and focus',async()=>{
    mount();await modulesReady();
    assert.equal(poll.callback(room(2,{game:game(2,{pending:pendingQuestion('q1'),allowedCommands:['ANSWER']})})),true);
    assert.equal(poll.callback(room(3,{game:game(3,{pending:pendingQuestion('q1',true),lastAnswer:answer,
        lastAnswerEventId:'a1',allowedCommands:['ACK']})})),true);
    const tutor=descendants(root).find(n=>n.tagName==='BUTTON' && n.textContent==='Ask Tutor');
    assert.ok(tutor);tutor.emit('click');
    const input=descendants(root).find(n=>n.tagName==='INPUT');
    assert.ok(input);input.value='Keep my question';input.focus();
    const doc=root.ownerDocument, original=doc.createElement;
    doc.createElement=function(tag){if(tag==='h3')throw new Error('Renderer unavailable');return original.call(this,tag);};
    try {
        assert.equal(poll.callback(room(4,{game:game(4,{pending:pendingQuestion('q2'),allowedCommands:['ANSWER']})})),false);
    } finally {doc.createElement=original;}
    assert.equal(doc.activeElement,input);assert.equal(input.isConnected,true);
    assert.equal(input.value,'Keep my question');
    assert.match(root.textContent,/Correct!/);
    assert.equal(poll.callback(room(4,{game:game(4,{pending:pendingQuestion('q2'),allowedCommands:['ANSWER']})})),true);
    assert.equal(input.isConnected,false);
    assert.equal(poll.callback(room(5,{game:game(5,{pending:pendingQuestion('q2',true),lastAnswer:answer,
        lastAnswerEventId:'a2',allowedCommands:['ACK']})})),true);
    assert.match(root.textContent,/Correct!/);
});

test('accessibility failures do not prevent acceptance or replacing the reconnect poll',async()=>{
    mount();await modulesReady();
    const live=root.querySelector('[data-access-live]');
    Object.defineProperty(live,'textContent',{configurable:true,set(){throw new Error('Live region failed');}});
    assert.equal(poll.callback(room(2,{game:game(2,{activePlayer:'BLUE'})})),true);
    const old=poll;
    const query=root.querySelector;
    root.querySelector=function(selector){if(selector==='[data-access-live]')throw new Error('Accessibility unavailable');return query.call(this,selector);};
    try{
        response=()=>room(3);
        descendants(root).find(node=>node.dataset.focusKey==='reconnect').emit('click');
        await new Promise(resolve=>setImmediate(resolve));
        assert.equal(old.signal.aborted,true);assert.equal(poll.gv,3);
        assert.match(root.textContent,/Reconnected/);
    }finally{root.querySelector=query;delete live.textContent;}
});

test('initial render failure releases waiting and permits another command or reconnect',async()=>{
    mount();await modulesReady();
    const doc=root.ownerDocument, original=doc.createElement;
    doc.createElement=function(tag){if(tag==='div')throw new Error('Render failed');return original.call(this,tag);};
    try {
        assert.equal(await dispatchCommand('ROLL'),false);
        assert.equal(calls.length,0);
        descendants(root).find(node=>node.dataset.focusKey==='reconnect').emit('click');
        await new Promise(resolve=>setImmediate(resolve));
        assert.equal(calls.length,0);
    } finally {doc.createElement=original;}
    assert.equal(await dispatchCommand('ROLL'),true);
    assert.equal(calls.length,1);
});

test('final DOM update failure rolls back the live controls and focus and keeps the prior version',async()=>{
    mount();await modulesReady();
    const roll=descendants(root).find(node=>node.dataset.focusKey==='ROLL');
    roll.focus();
    const sidebar=descendants(root).find(n=>n.className==='game-sidebar');
    const oldBoard=descendants(root).find(n=>n.className==='tigger-board');
    const original=sidebar.replaceChild;
    let injected=false;
    sidebar.replaceChild=function(next,prior){
        if(!injected && next.className==='game-actions'){injected=true;throw new Error('DOM commit failed');}
        return original.call(this,next,prior);
    };
    try{
        assert.equal(poll.callback(room(2,{game:game(2,{activePlayer:'BLUE'})})),false);
    }finally{sidebar.replaceChild=original;}
    assert.equal(injected,true);
    assert.equal(root.ownerDocument.activeElement,roll);
    assert.equal(roll.isConnected,true);
    assert.equal(oldBoard.isConnected,true);
    assert.match(root.textContent,/Magi/);
    assert.equal(await dispatchCommand('ROLL'),true);
    assert.equal(calls[0].body.expectedVersion,1);
});

const findButton = label => descendants(root).find(n=>n.tagName==='BUTTON' && n.textContent===label);
const rollDto={regular:5,multiplier:null,kind:'NORMAL',commonSteps:5,homeSteps:5};
const lastRoll=(version,eventId='dice-1')=>({version,eventId,actor:'RED',commandType:'ROLL',diceDifficulty:'EASY',roll:rollDto});
const status=(version,state)=>({gameId:'game-1',version,state});
const tick=()=>new Promise(resolve=>setImmediate(resolve));

test('clock advances without snapshots, freezes on pause and clears on destruction',async()=>{
    let now=0, interval, cleared=false;
    mount(room(),{now:()=>now,setInterval:fn=>{interval=fn;return 42;},clearInterval:id=>{assert.equal(id,42);cleared=true;}});
    now=5300; interval();
    assert.equal(descendants(root).find(n=>n.className==='game-timer').textContent,'0:05');
    assert.equal(poll.callback(room(2,{game:game(2,{paused:true,elapsedMillis:5300})})),true);
    now=11000;interval();
    assert.equal(descendants(root).find(n=>n.className==='game-timer').textContent,'0:05');
    handle.destroy();assert.equal(cleared,true);
});
test('same-version permissions remove board callbacks and bot seats cannot take a turn',async()=>{
    const move={tokenId:1,path:[],destination:null,destinationState:'FINISHED'};
    const tokenDto={tokenId:1,owner:'RED',state:'CASTLE',pathId:null,index:null,x:.2,y:.2};
    const selecting={phase:'WAITING_FOR_SELECTION',allowedCommands:['SELECT_TOKEN'],legalMoves:[move],tokens:[tokenDto]};
    mount(room(1,{game:game(1,selecting)}));await modulesReady();
    const prior=descendants(root).find(n=>n.dataset.tokenId==='1');assert.equal(prior.disabled,false);
    assert.equal(poll.callback(room(2,{game:game(1,{...selecting,players:[{...RED,kind:'BOT'},BLUE]})})),true);
    const current=descendants(root).find(n=>n.dataset.tokenId==='1');assert.equal(current.disabled,true);
    assert.equal(current.dataset.focusKey,undefined);prior.emit('click');current.emit('click');
    assert.equal(calls.length,0);
});
test('dice survives a turn without legal roll and rejects older event evidence',async()=>{
    mount(room(2,{game:game(2,{lastRoll:lastRoll(1),roll:null})}));await modulesReady();
    assert.match(root.textContent,/Regular die: 5/);
    assert.equal(poll.callback(room(3,{game:game(3,{lastRoll:lastRoll(1),roll:null,activePlayer:'BLUE'})})),true);
    assert.match(root.textContent,/Last roll: RED/);
    assert.equal(poll.callback(room(4,{game:game(4,{lastRoll:null})})),false);
});
test('authenticated reconnect restores an older unconfirmed game and resets presentation',async()=>{
    const now=()=>0;
    mount(room(27,{game:game(6,{activePlayer:'BLUE',lastRoll:lastRoll(5,'later-dice'),
        elapsedMillis:19000,saveStatus:status(6,'PENDING')})}),{now});
    await modulesReady();
    const prior=poll;
    const restored=room(10,{game:game(3,{lastRoll:lastRoll(2,'earlier-dice'),
        elapsedMillis:3000,saveStatus:status(3,'PENDING')})});
    assert.equal(prior.callback(restored),false);
    response=()=>restored;
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(prior.signal.aborted,true);
    assert.equal(poll.gv,3);assert.equal(poll.rv,10);
    assert.match(root.textContent,/restored an earlier saved state/i);
    assert.match(root.querySelector('[data-access-live]').textContent,/restored an earlier saved state.*Roll the dice/i);
    assert.equal(descendants(root).find(n=>n.className==='game-timer').textContent,'0:03');
    assert.equal(prior.callback(room(28,{game:game(7)})),false);
    assert.equal(poll.callback(room(11,{game:game(2)})),false);
    response=()=>({accepted:true,snapshot:game(4,{lastRoll:lastRoll(4,'new-dice')}),events:[]});
    assert.equal(await dispatchCommand('ROLL'),true);
    assert.equal(calls.at(-1).body.expectedVersion,3);
});

test('reconnect cancels an outstanding command and ignores a transport that returns it later',async()=>{
    let oldResolve, oldSignal;
    const requests=[];
    mount(room(6),{},{
        request(path,method,body,token,{signal}){
            requests.push({path,body,signal});
            if (path.endsWith('/reconnect')) return Promise.resolve(room(3));
            if (requests.length===1) {
                oldSignal=signal;
                return new Promise(resolve=>oldResolve=resolve);
            }
            return Promise.resolve({accepted:true,snapshot:game(4),events:[]});
        }
    });
    await modulesReady();
    const old=dispatchCommand('ROLL');
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(oldSignal.aborted,true);
    assert.equal(poll.gv,3);
    oldResolve({accepted:true,snapshot:game(7,{activePlayer:'BLUE'}),events:[]});
    assert.equal(await old,false);
    assert.equal(await dispatchCommand('ROLL'),true);
    assert.equal(requests.at(-1).body.expectedVersion,3);
    assert.equal(requests.length,3);
});

test('rollback discards an old Tutor request and rebuilds only the recovered question feedback',async()=>{
    let tutorSignal, resolveTutor;
    mount(room(4,{game:game(4,{pending:pendingQuestion('q-new'),allowedCommands:['ANSWER']})}),{},{
        request(path,method,body,token,{signal}){
            if(path.endsWith('/tutor')) {
                tutorSignal=signal;return new Promise(resolve=>resolveTutor=resolve);
            }
            if(path.endsWith('/reconnect')) return Promise.resolve(room(2,{game:game(2,{
                pending:{...pendingQuestion('q-old',true),question},lastAnswer:answer,
                lastAnswerEventId:'old-answer',allowedCommands:['ACK']
            })}));
            throw Error('Unexpected request');
        }
    });
    await modulesReady();
    assert.equal(poll.callback(room(6,{game:game(6,{pending:pendingQuestion('q-new',true),
        lastAnswer:answer,lastAnswerEventId:'new-answer',allowedCommands:['ACK']})})),true);
    findButton('Ask Tutor').emit('click');
    const input=descendants(root).find(n=>n.tagName==='INPUT');input.value='Explain this';
    const form=descendants(root).find(n=>n.tagName==='FORM');
    form.emit('submit');await tick();
    assert.ok(tutorSignal);
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(tutorSignal.aborted,true);
    assert.equal(input.isConnected,false);
    assert.equal(poll.gv,2);
    assert.match(root.textContent,/Correct!/);
    assert.ok(findButton('Ask Tutor'));
    resolveTutor({text:'Old response'});await tick();
    assert.doesNotMatch(root.textContent,/Old response/);
});

test('reconnect below an earlier confirmed checkpoint blocks commands with a consistency error',async()=>{
    mount(room(5,{game:game(5,{saveStatus:status(5,'SUCCESS')})}));await modulesReady();
    assert.equal(poll.callback(room(6,{game:game(6,{saveStatus:status(6,'PENDING')})})),true);
    const original=poll;
    response=()=>room(3);
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(original.signal.aborted,false);
    assert.match(root.textContent,/consistency error/i);
    assert.equal(await dispatchCommand('ROLL'),false);
    assert.equal(original.callback(room(7)),false);
    response=()=>room(8,{game:game(6,{saveStatus:status(6,'PENDING')})});
    findButton('Reconnect').emit('click');await tick();
    assert.equal(original.signal.aborted,true);
    assert.equal(poll.gv,6);
});

test('replay requires same-version durable success, cancels stale frames and cannot submit commands',async()=>{
    const finished={phase:'GAME_FINISHED',ranking:['RED','BLUE'],allowedCommands:[]};
    let requests=[];
    mount(room(3,{game:game(3,{...finished,saveStatus:status(3,'PENDING')})}),{},
        {replayFrame(code,token,index,{signal}){return new Promise(resolve=>requests.push({index,signal,resolve}));}});
    await modulesReady();assert.equal(findButton('Replay').disabled,true);
    assert.equal(poll.callback(room(4,{game:game(3,{...finished,saveStatus:status(3,'SUCCESS')})})),true);
    assert.equal(findButton('Replay').disabled,false);
    findButton('Replay').emit('click');assert.equal(requests.length,1);
    findButton('Last').emit('click');assert.equal(requests[0].signal.aborted,true);
    const page=i=>({gameId:'game-1',version:3,frameCount:4,index:i,frames:[game(i)]});
    requests[1].resolve(page(3));await tick();requests[0].resolve(page(0));await tick();
    assert.match(root.textContent,/Frame 4 of 4/);
    assert.equal(await dispatchCommand('ROLL'),false);assert.equal(calls.length,0);
    findButton('Back to results').emit('click');assert.equal(requests[1].signal.aborted,true);
    assert.equal(poll.callback(room(5,{game:game(3,{...finished,saveStatus:status(3,'ERROR')})})),true);
    assert.equal(findButton('Replay').disabled,true);
    assert.match(root.textContent,/Save failed/);
});


test('authenticated reconnect resets room cursor after restart without regressing game versions',async()=>{
    mount(room(27,{game:game(0)}));await modulesReady();
    const original=poll;
    const restored=room(10,{game:game(1,{activePlayer:'BLUE',saveStatus:status(1,'PENDING')})});
    assert.equal(original.callback(restored),false,'ordinary polling cannot reset the room cursor');
    response=()=>restored;
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(calls[0].path,'/api/rooms/ABC123/reconnect');
    assert.equal(calls[0].token,'seat-token');
    assert.equal(original.signal.aborted,true);
    assert.notEqual(poll,original);
    assert.equal(poll.rv,10);assert.equal(poll.gv,1);
    assert.match(root.textContent,/Roni/);
    assert.equal(original.callback(room(99,{game:game(99)})),false,'discard previous poll generation');
    assert.equal(poll.callback(room(11,{game:game(0)})),false,'cannot roll game version backwards');
    assert.equal(poll.callback(room(11,{game:game(2)})),true);
    assert.match(root.textContent,/Magi/);
});

test('reconnect rejects a different game, profile or seat and leaves previous poll intact',async()=>{
    mount(room(27,{game:game(5,{activePlayer:'BLUE'})}));await modulesReady();
    const original=poll;
    for (const restored of [
        room(10,{game:game(4,{gameId:'another-game'})}),
        room(10,{game:game(4,{players:[{...RED,profileId:'other'},BLUE]})}),
        room(10,{game:game(4,{players:[{...RED,kind:'BOT'},BLUE]})}),
        room(10,{game:game(4),connected:['BLUE']})
    ]) {
        response=()=>restored;
        findButton('Resynchronize').emit('click');await tick();
        assert.equal(poll,original);assert.equal(original.signal.aborted,false);
        assert.match(root.textContent,/Invalid reconnection response/);
        assert.equal(await dispatchCommand('ROLL'),false);
    }
});

test('newer save failure revokes open replay, aborts frames and rejects older or duplicate success',async()=>{
    const finished={phase:'GAME_FINISHED',ranking:['RED','BLUE'],allowedCommands:[]};
    const saved=(rv,state)=>room(rv,{game:game(3,{...finished,saveStatus:state===null?null:status(3,state)})});
    let resolveFrame, frameSignal;
    mount(saved(27,'SUCCESS'),{},{
        replayFrame(code,token,index,{signal}){
            frameSignal=signal;return new Promise(resolve=>{resolveFrame=resolve;});
        }
    });
    await modulesReady();
    findButton('Replay').emit('click');assert.equal(frameSignal.aborted,false);
    assert.equal(poll.callback(saved(28,'ERROR')),true);
    assert.equal(frameSignal.aborted,true);
    assert.equal(descendants(root).find(n=>n.className==='game-replay').hidden,true);
    assert.equal(findButton('Replay').disabled,true);
    assert.match(root.textContent,/Save failed/);
    resolveFrame({gameId:'game-1',version:3,frameCount:4,index:0,frames:[game(0)]});await tick();
    assert.equal(findButton('Back to results'),undefined);
    assert.equal(poll.callback(saved(27,'SUCCESS')),false);
    assert.equal(poll.callback(saved(28,'SUCCESS')),true);
    assert.equal(findButton('Replay').disabled,true);
    assert.equal(poll.callback(saved(29,'SUCCESS')),true);
    assert.equal(findButton('Replay').disabled,false);
    assert.equal(poll.callback(saved(30,'PENDING')),true);
    assert.equal(findButton('Replay').disabled,true);
    assert.equal(poll.callback(saved(31,'SUCCESS')),true);
    assert.equal(poll.callback(saved(32,null)),true);
    assert.equal(findButton('Replay').disabled,true);
    assert.equal(poll.callback(saved(32,'SUCCESS')),true);
    assert.equal(findButton('Replay').disabled,true);
});

test('delayed command response without room cursor cannot replace ordered save evidence',async()=>{
    const finished={phase:'GAME_FINISHED',ranking:['RED','BLUE'],allowedCommands:[]};
    mount();await modulesReady();
    let resolve;
    response=()=>new Promise(r=>{resolve=r;});
    const command=dispatchCommand('ROLL');
    assert.equal(poll.callback(room(4,{game:game(2,{...finished,saveStatus:status(2,'ERROR')})})),true);
    resolve({accepted:true,snapshot:game(2,{...finished,saveStatus:status(2,'SUCCESS')}),events:[]});
    assert.equal(await command,true);
    assert.equal(findButton('Replay').disabled,true);
    assert.match(root.textContent,/Save failed/);
});

test('authenticated reconnect can revoke a stale success receipt at the same game version',async()=>{
    const finished={phase:'GAME_FINISHED',ranking:['RED','BLUE'],allowedCommands:[]};
    mount(room(27,{game:game(3,{...finished,saveStatus:status(3,'SUCCESS')})}));await modulesReady();
    const original=poll;
    response=()=>room(10,{game:game(3,{...finished,saveStatus:status(3,'ERROR')})});
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(original.signal.aborted,true);assert.equal(poll.rv,10);assert.equal(poll.gv,3);
    assert.equal(findButton('Replay').disabled,true);
    assert.match(root.textContent,/Save failed/);
});

const finalRoom=(rv,state,version=3,more={})=>room(rv,{game:game(version,{
    phase:'GAME_FINISHED',ranking:['RED','BLUE'],allowedCommands:[],
    saveStatus:state ? status(version,state) : null,...more
})});

test('unconfirmed final save preserves the seat and gates even stale leave/report clicks until retry',async t=>{
    const removed=[];
    const previous=Object.getOwnPropertyDescriptor(globalThis,'sessionStorage');
    Object.defineProperty(globalThis,'sessionStorage',{configurable:true,value:{removeItem:key=>removed.push(key)}});
    t.after(()=>{if(previous)Object.defineProperty(globalThis,'sessionStorage',previous);else delete globalThis.sessionStorage;});
    mount(finalRoom(1,null)); await modulesReady();
    for (const [i,state] of [null,'PENDING','ERROR'].entries()) {
        assert.equal(poll.callback(finalRoom(i+2,state)),true);
        for (const name of ['Leave game','View learning report','Replay']) {
            const control=findButton(name);
            assert.equal(control.disabled,true,name);
            control.disabled=false;control.emit('click');
        }
        assert.equal(findButton('Save game').disabled,false);
        assert.equal(calls.length,0);
    }
    assert.equal(poll.callback(finalRoom(5,'SUCCESS',3,{saveStatus:status(2,'SUCCESS')})),false);
    assert.equal(poll.callback(finalRoom(5,'SUCCESS',3,{saveStatus:{...status(3,'SUCCESS'),gameId:'other'}})),false);
    assert.deepEqual(removed,[]);
    response=()=>finalRoom(6,'SUCCESS');
    findButton('Save game').emit('click');findButton('Save game').emit('click');await tick();
    assert.equal(calls.length,1);
    assert.equal(findButton('Replay').disabled,false);
    response=()=>({profileId:'p1',attempts:0});
    findButton('View learning report').emit('click');await tick();
    assert.match(root.textContent,/No answers recorded/);
    findButton('Leave game').emit('click');await tick();
    assert.deepEqual(removed,['tigger.roomSeat.v1']);
});

test('abandoned games allow departure but require the matching save before exposing a learning report',async()=>{
    const abandoned={abandoned:true,phase:'RESOLVING',ranking:[]};
    let left=false;
    mount(finalRoom(1,null,3,abandoned),{onLeave:()=>{left=true;}});await modulesReady();
    for (const [i,state] of [null,'PENDING','ERROR'].entries()) {
        assert.equal(poll.callback(finalRoom(i+2,state,3,abandoned)),true);
        assert.equal(findButton('Leave game').disabled,false,'departure remains independent');
        const report=findButton('View learning report');
        assert.equal(report.disabled,true,state);
        report.disabled=false;report.emit('click');await tick();
        assert.equal(calls.length,0,'stale click must not request an unconfirmed report');
        report.disabled=true; // Restore the deliberately bypassed DOM flag.
    }
    assert.equal(poll.callback(finalRoom(5,'SUCCESS',3,{...abandoned,saveStatus:status(2,'SUCCESS')})),false);
    assert.equal(poll.callback(finalRoom(5,'SUCCESS',3,{...abandoned,saveStatus:{...status(3,'SUCCESS'),gameId:'other'}})),false);
    assert.equal(findButton('View learning report').disabled,true);
    assert.equal(poll.callback(finalRoom(5,'SUCCESS',3,abandoned)),true);
    assert.equal(findButton('View learning report').disabled,false);
    response=()=>({profileId:'p1',attempts:0});
    findButton('View learning report').emit('click');await tick();
    assert.match(root.textContent,/No answers recorded/);
    assert.equal(poll.callback(finalRoom(6,'ERROR',3,abandoned)),true);
    assert.doesNotMatch(root.textContent,/No answers recorded/);
    assert.equal(findButton('View learning report').disabled,true);
    response=()=>null;
    findButton('Leave game').emit('click');await tick();
    assert.equal(left,true,'an abandoned game can still be left without a confirmed save');
});

test('late abandoned-game report is discarded when matching save confirmation is revoked',async()=>{
    const abandoned={abandoned:true,phase:'RESOLVING',ranking:[]};
    mount(finalRoom(3,'SUCCESS',3,abandoned));await modulesReady();
    let resolve;response=()=>new Promise(r=>{resolve=r;});
    findButton('View learning report').emit('click');
    assert.equal(poll.callback(finalRoom(4,'PENDING',3,abandoned)),true);
    resolve({profileId:'p1',attempts:0});await tick();
    assert.doesNotMatch(root.textContent,/No answers recorded/);
    assert.equal(findButton('View learning report').disabled,true);
    assert.equal(findButton('Leave game').disabled,false);
});

test('late learning reports are discarded after revocation, version changes, replay or destroy',async()=>{
    for(const action of ['revoke','version','replay','destroy']){
        mount(finalRoom(3,'SUCCESS'),{},{replayFrame:()=>new Promise(()=>{})});await modulesReady();
        let resolve;response=()=>new Promise(r=>{resolve=r;});
        findButton('View learning report').emit('click');
        if(action==='destroy')handle.destroy();
        else if(action==='replay')findButton('Replay').emit('click');
        else poll.callback(finalRoom(4,action==='revoke'?'ERROR':'SUCCESS',action==='version'?4:3));
        resolve({profileId:'p1',attempts:0});await tick();
        assert.doesNotMatch(root.textContent,/No answers recorded/);
    }
});

test('disconnect freezes the clock, blocks commands and restores only accepted server state',async()=>{
    let now=0,timer,notify,receive;
    mount(room(2),{now:()=>now,setInterval:fn=>{timer=fn;return 1;},clearInterval:()=>{}},{
        pollRoom(code,token,rv,gv,callback,signal,onConnection){
            notify=onConnection;receive=callback;return new Promise(()=>{});
        }
    });
    await modulesReady();now=4000;timer();notify(false);now=30000;timer();
    assert.match(root.textContent,/Reconnecting/);
    assert.match(root.querySelector('[data-access-live]').textContent,/Connection unavailable/);
    assert.doesNotMatch(root.querySelector('[data-access-live]').textContent,/Roll the dice/);
    assert.equal(descendants(root).find(n=>n.className==='game-timer').textContent,'0:04');
    assert.equal(await dispatchCommand('ROLL'),false);
    for(const name of ['Save game','Vote to pause','Roll the dice'])assert.equal(findButton(name).disabled,true);
    assert.equal(receive(room(1)),false);
    assert.equal(receive(room(3,{game:game(3,{players:null})})),false);
    assert.equal(await dispatchCommand('ROLL'),false);
    assert.equal(receive(room(2,{game:game(2,{elapsedMillis:12000})})),true);notify(true);
    now+=1000;timer();
    assert.equal(descendants(root).find(n=>n.className==='game-timer').textContent,'0:13');
    assert.equal(findButton('Roll the dice').disabled,false);
    assert.match(root.querySelector('[data-access-live]').textContent,/Roll the dice/);
    notify(false);assert.equal(receive(room(3,{game:game(3,{paused:true,elapsedMillis:15000})})),true);notify(true);
    assert.equal(await dispatchCommand('ROLL'),false);
    notify(false);assert.equal(receive(room(4,{game:game(4,{activePlayer:'BLUE'})})),true);notify(true);
    assert.equal(await dispatchCommand('ROLL'),false);assert.equal(calls.length,0);
    handle.destroy();const afterClose=root.textContent;notify(false);assert.equal(root.textContent,afterClose);
});

test('live and replay use recorded dice difficulty without animating replay',async()=>{
    const last={...lastRoll(2),diceDifficulty:'HARD',roll:{...rollDto,multiplier:3}};
    const data={difficulty:'HARD',lastRoll:last};
    mount(finalRoom(3,'SUCCESS',3,data),{},{replayFrame:async(code,token,i)=>({
        gameId:'game-1',version:3,frameCount:4,index:i,frames:[game(i,i===3?data:{})]
    })});await modulesReady();
    assert.match(root.textContent,/UltraBoost: 3/);
    findButton('Replay').emit('click');await tick();
    findButton('Last').emit('click');await tick();
    const host=descendants(root).find(n=>n.className==='game-replay');
    assert.match(host.textContent,/UltraBoost: 3/);
    assert.ok(descendants(host).filter(n=>n.className==='bonus-die').every(d=>d.dataset.motion==='false'));
    findButton('First').emit('click');await tick();assert.doesNotMatch(host.textContent,/UltraBoost/);
});

test('podium follows recorded rank, retains fourth place and never celebrates incomplete or abandoned games',async()=>{
    const players=['RED','BLUE','GREEN','YELLOW'].map((color,i)=>({...RED,color,name:'Alex',avatarId:['owl','tiger','fox','cat'][i],kind:i?'BOT':'HUMAN'}));
    const ranking=['GREEN','BLUE','YELLOW','RED'];
    for(const count of [2,3,4]){
        const seats=players.slice(0,count),order=ranking.filter(c=>seats.some(p=>p.color===c));
        mount(finalRoom(4,'ERROR',4,{players:seats,ranking:order}));await modulesReady();
        const podium=descendants(root).find(n=>n.className==='victory-podium');
        assert.ok(podium);assert.equal(podium.children.length,Math.min(count,3));
        assert.match(podium.children[0].textContent,new RegExp(order[0]));
        assert.deepEqual(podium.children.map(step=>step.children[0].src),
            order.slice(0,3).map(rank=>'/avatars/'+seats.find(p=>p.color===rank).avatarId+'.png'));
        assert.equal(podium.dataset.celebrate,'false');
        assert.match(root.textContent,/Winner: Alex/);
        const list=descendants(root).find(n=>n.tagName==='OL');
        assert.deepEqual(list.children.map(n=>n.textContent),order.map(c=>'Alex ('+c+')'));
        assert.equal(findButton('Leave game').disabled,true);
    }
    for(const fields of [{ranking:['RED']},{abandoned:true},{ranking:['RED','RED']}]){
        mount(finalRoom(5,'SUCCESS',5,fields));await modulesReady();
        assert.doesNotMatch(root.textContent,/Winner:/);
        assert.ok(!descendants(root).some(n=>n.className==='victory-podium'));
    }
});

test('reject another profile’s learning report and clear the visible report on save revocation',async()=>{
    mount(finalRoom(3,'SUCCESS'));await modulesReady();
    response=()=>({profileId:'p2',attempts:0});
    findButton('View learning report').emit('click');await tick();
    assert.doesNotMatch(root.textContent,/No answers recorded/);
    assert.match(root.textContent,/does not match/);
    response=()=>({profileId:'p1',attempts:0});
    findButton('View learning report').emit('click');await tick();
    assert.match(root.textContent,/No answers recorded/);
    poll.callback(finalRoom(4,'ERROR'));
    assert.doesNotMatch(root.textContent,/No answers recorded/);
});

test('revocation during leave retains the seat and allows a retry',async()=>{
    let resolve,left=false;
    mount(finalRoom(3,'SUCCESS'),{onLeave:()=>{left=true;}});await modulesReady();
    response=()=>new Promise(r=>{resolve=r;});
    findButton('Leave game').emit('click');
    poll.callback(finalRoom(4,'ERROR'));
    resolve(null);await tick();
    assert.equal(left,false);assert.equal(findButton('Save game').disabled,false);
    assert.equal(findButton('Leave game').disabled,true);
});

test('opponent roll in a hard game uses only its easy die, legacy multipliers stay neutral',async()=>{
    mount(room(2,{game:game(2,{difficulty:'HARD',lastRoll:{...lastRoll(2),commandType:'OPPONENT_ROLL'}})}));
    await modulesReady();assert.match(root.textContent,/Regular die: 5/);
    assert.doesNotMatch(root.textContent,/Boost|Multiplier/);
    mount(room(3,{game:game(3,{difficulty:'HARD',roll:{...rollDto,multiplier:4}})}));
    await modulesReady();assert.match(root.textContent,/Multiplier: 4/);
});

test('resynchronization and accessibility changes do not repeat the victory animation',async()=>{
    mount(finalRoom(3,'SUCCESS'));await modulesReady();
    const podium=()=>descendants(root).find(n=>n.className==='victory-podium');
    handle.setAccessProfile({...access,reducedMotion:false});
    assert.equal(podium().dataset.celebrate,'false');
    poll.callback(finalRoom(4,'SUCCESS'));
    assert.equal(podium().dataset.celebrate,'false');
    assert.equal(handle.mayLeave(),true);
});

test('online live region follows seat permissions including same-version presence changes', async()=>{
    mount(room(1,{game:game(1,{activePlayer:'BLUE'}),connected:['RED','BLUE']}));
    const live=()=>root.querySelector('[data-access-live]').textContent;
    assert.match(live(),/Waiting for Roni/);
    assert.doesNotMatch(live(),/Roll the dice/);
    assert.equal(poll.callback(room(2,{game:game(2),connected:['BLUE']})),true);
    assert.match(live(),/Connection unavailable/);
    assert.equal(await dispatchCommand('ROLL'),false);
    assert.equal(poll.callback(room(3,{game:game(2),connected:['RED','BLUE']})),true);
    assert.match(live(),/Roll the dice/);
    assert.equal(await dispatchCommand('ROLL'),true);
});

test('rollback to an opponent turn announces recovery without offering unavailable actions',async()=>{
    mount(room(6));await modulesReady();
    response=()=>room(2,{game:game(2,{activePlayer:'BLUE'})});
    findButton('Resynchronize').emit('click');await tick();
    const live=root.querySelector('[data-access-live]').textContent;
    assert.match(live,/restored an earlier saved state.*Waiting for Roni/i);
    assert.doesNotMatch(live,/Roll the dice|Choose|Continue/);
    assert.equal(await dispatchCommand('ROLL'),false);
});

test('a poll changing the actor during an outstanding command updates the waiting announcement immediately',async()=>{
    let complete;
    mount();response=()=>new Promise(resolve=>complete=resolve);
    const request=dispatchCommand('ROLL');
    const live=()=>root.querySelector('[data-access-live]').textContent;
    assert.match(live(),/Waiting for the current action/);
    assert.doesNotMatch(live(),/Roll the dice/);
    assert.equal(poll.callback(room(2,{game:game(2,{activePlayer:'BLUE'})})),true);
    assert.match(live(),/Waiting for Roni/);
    complete({accepted:true,snapshot:game(2,{activePlayer:'BLUE'}),events:[]});
    await request;
    assert.match(live(),/Waiting for Roni/);
});

test('authenticated recovery can replace earlier dice evidence at equal or higher game versions',async()=>{
    for(const [version,recoveredRoll] of [[6,lastRoll(2,'saved-dice')],[7,lastRoll(2,'saved-dice')],
        [6,null],[7,lastRoll(5,'replacement-dice')]]) {
        mount(room(10,{game:game(1,{saveStatus:status(1,'SUCCESS')})}));
        await modulesReady();
        assert.equal(poll.callback(room(11,{game:game(6,{lastRoll:lastRoll(5,'unsaved-dice')})})),true);
        const original=poll;
        const recovered=room(12,{game:game(version,{lastRoll:recoveredRoll})});
        assert.equal(original.callback(recovered),false,'Ordinary polling must remain monotonic');
        response=()=>recovered;
        findButton('Resynchronize').emit('click');await tick();
        assert.equal(original.signal.aborted,true);
        assert.equal(poll.gv,version);
        assert.doesNotMatch(root.textContent,/Invalid reconnection response|consistency error/i);
        assert.match(root.textContent,/restored an earlier saved state/i);
        assert.equal(findButton('Roll the dice').disabled,false);
        if(recoveredRoll===null)assert.doesNotMatch(root.textContent,/Last roll:/);
        else assert.match(root.textContent,/Last roll: RED/);
    }
});

test('delayed reconnect cannot discard a newer poll or mistake its new confirmation for lost data',async()=>{
    for(const newerStatus of ['SUCCESS','PENDING']) {
        mount(room(10,{game:game(3,{saveStatus:status(3,'SUCCESS')})}));await modulesReady();
        const original=poll;
        let resolve;response=()=>new Promise(r=>resolve=r);
        findButton('Resynchronize').emit('click');
        assert.equal(original.callback(room(12,{game:game(5,{lastRoll:lastRoll(4,'latest'),saveStatus:status(5,newerStatus)})})),true);
        resolve(room(11,{game:game(4,{activePlayer:'BLUE',saveStatus:status(4,'PENDING')})}));await tick();
        assert.equal(original.signal.aborted,false);
        assert.equal(poll,original);
        assert.doesNotMatch(root.textContent,/consistency error|restored an earlier saved state/i);
        assert.match(root.textContent,/Last roll: RED/);
        assert.equal(findButton('Roll the dice').disabled,false);
        response=()=>({accepted:true,snapshot:game(6,{lastRoll:lastRoll(4,'latest')}),events:[]});
        assert.equal(await dispatchCommand('ROLL'),true);
        assert.equal(calls.at(-1).body.expectedVersion,5);
    }
});

test('delayed reconnect preserves same-game-version newer room presence and save evidence',async()=>{
    mount(room(10,{game:game(5,{saveStatus:status(5,'PENDING')})}));await modulesReady();
    const original=poll;
    let resolve;response=()=>new Promise(r=>resolve=r);
    findButton('Resynchronize').emit('click');
    assert.equal(original.callback(room(12,{game:game(5,{saveStatus:status(5,'SUCCESS')}),connected:['RED','BLUE']})),true);
    resolve(room(11,{game:game(5,{saveStatus:status(5,'PENDING')}),connected:['RED']}));await tick();
    assert.equal(poll,original);
    assert.equal(original.signal.aborted,false);
    assert.doesNotMatch(root.textContent,/consistency error/i);
    // The accepted confirmation must remain protected if a later genuine recovery loses it.
    response=()=>room(13,{game:game(4)});
    findButton('Resynchronize').emit('click');await tick();
    assert.match(root.textContent,/consistency error/i);
    assert.equal(await dispatchCommand('ROLL'),false);
});

test('failed answer respects transport disconnect, seat presence and actor changes during submission',async()=>{
    for(const revoke of ['transport','presence','actor','paused','allowed']) {
        let notify, reject;
        mount(room(3,{game:game(3,{pending:pendingQuestion('q1'),allowedCommands:['ANSWER']}),connected:['RED','BLUE']}),{},{
            pollRoom(code,token,rv,gv,callback,signal,onConnection) {
                poll={code,token,rv,gv,callback,signal};notify=onConnection;
                return new Promise(resolve=>signal.addEventListener('abort',resolve,{once:true}));
            }
        });
        await modulesReady();
        const callsBefore=calls.length;
        const choices=()=>['A. One','B. Two','C. Three','D. Four'].map(findButton);
        response=()=>new Promise((_,r)=>reject=r);
        choices()[0].emit('click');
        assert.ok(choices().every(b=>b.disabled));
        if(revoke==='transport')notify(false);
        else {
            const next=game(3,{pending:pendingQuestion('q1'),allowedCommands:['ANSWER']});
            if(revoke==='actor')next.pending.actor='BLUE';
            if(revoke==='paused')next.paused=true;
            if(revoke==='allowed')next.allowedCommands=[];
            assert.equal(poll.callback(room(4,{game:next,connected:revoke==='presence'?['BLUE']:['RED','BLUE']})),true);
        }
        reject(Error('Please try again.'));await tick();
        assert.ok(choices().every(b=>b.disabled),revoke);
        assert.doesNotMatch(root.textContent,/Please try again|Choose an answer/i,revoke);
        assert.equal(await dispatchCommand('ANSWER',0),false);
        assert.equal(calls.length,callsBefore+1);
        if(revoke==='transport')notify(true);
        else assert.equal(poll.callback(room(5,{game:game(3,{pending:pendingQuestion('q1'),allowedCommands:['ANSWER']}),connected:['RED','BLUE']})),true);
        assert.ok(choices().every(b=>!b.disabled),revoke);
        assert.match(root.querySelector('[data-access-live]').textContent,/Choose an answer/);
    }
});

test('a failed answer remains retryable if the same question is still authorized',async()=>{
    mount(room(3,{game:game(3,{pending:pendingQuestion('q1'),allowedCommands:['ANSWER']})}));
    await modulesReady();
    response=()=>Promise.reject(Error('Temporary failure'));
    findButton('A. One').emit('click');await tick();
    assert.match(root.textContent,/Answer was not accepted. Please try again/);
    assert.equal(findButton('A. One').disabled,false);
});

test('a newer authenticated recovery below a checkpoint still blocks even if a poll advanced in flight',async()=>{
    mount(room(10,{game:game(3,{saveStatus:status(3,'SUCCESS')})}));await modulesReady();
    const original=poll;
    let resolve;response=()=>new Promise(r=>resolve=r);
    findButton('Resynchronize').emit('click');
    assert.equal(original.callback(room(12,{game:game(5,{saveStatus:status(5,'SUCCESS')})})),true);
    resolve(room(13,{game:game(4)}));await tick();
    assert.equal(original.signal.aborted,false);
    assert.match(root.textContent,/consistency error/i);
    assert.equal(await dispatchCommand('ROLL'),false);
});

test('authenticated recovery rejects contradictory dice evidence from an already confirmed checkpoint',async()=>{
    const savedRoll=lastRoll(2,'confirmed-dice');
    const changedRoll={...savedRoll,roll:{...rollDto,regular:4,commonSteps:4,homeSteps:4}};
    const contradictions=[null,lastRoll(1,'older'),lastRoll(2,'different-event'),changedRoll,
        {...savedRoll,actor:'BLUE'},{...savedRoll,commandType:'OPPONENT_ROLL'},
        lastRoll(3,'invented-before-checkpoint'),lastRoll(5,'confirmed-dice')];
    for (const [version,roll] of contradictions.flatMap(roll=>[4,6,7].filter(v=>!roll||roll.version<=v).map(v=>[v,roll]))) {
        mount(room(10,{game:game(4,{lastRoll:savedRoll,saveStatus:status(4,'SUCCESS')})}));
        await modulesReady();
        const original=poll;
        assert.equal(original.callback(room(11,{game:game(6,{lastRoll:lastRoll(5,'unsaved-dice'),saveStatus:status(6,'PENDING')})})),true);
        response=()=>room(12,{game:game(version,{lastRoll:roll,saveStatus:status(version,'SUCCESS')})});
        findButton('Resynchronize').emit('click');await tick();
        assert.equal(poll,original);
        assert.equal(original.signal.aborted,false);
        assert.match(root.textContent,/consistency error.*confirmed.*roll/i);
        assert.equal(await dispatchCommand('ROLL'),false);
        assert.equal(original.callback(room(13,{game:game(8,{lastRoll:lastRoll(8,'blocked')})})),false);
        response=()=>room(14,{game:game(4,{lastRoll:savedRoll,saveStatus:status(4,'SUCCESS')})});
        findButton('Reconnect').emit('click');await tick();
        assert.equal(original.signal.aborted,true);
        assert.equal(poll.gv,4);
        assert.equal(findButton('Roll the dice').disabled,false);
    }
});

test('a later confirmed roll remains protected after save status revocation and unconfirmed actions',async()=>{
    const savedRoll=lastRoll(3,'confirmed-later');
    mount(room(1,{game:game(1,{lastRoll:null,saveStatus:status(1,'SUCCESS')})}));await modulesReady();
    const original=poll;
    assert.equal(original.callback(room(2,{game:game(4,{lastRoll:savedRoll,saveStatus:status(4,'SUCCESS')})})),true);
    assert.equal(original.callback(room(3,{game:game(4,{lastRoll:savedRoll,saveStatus:status(4,'ERROR')})})),true);
    assert.equal(original.callback(room(4,{game:game(7,{lastRoll:lastRoll(6,'unconfirmed')})})),true);
    // A genuine later roll after the confirmed checkpoint may replace the
    // latest unconfirmed roll, even at the same or a higher game version.
    response=()=>room(5,{game:game(7,{lastRoll:lastRoll(5,'recovered-new')})});
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(original.signal.aborted,true);
    const recovered=poll;
    // Restoring a previously confirmed prefix is also valid.
    response=()=>room(6,{game:game(4,{lastRoll:savedRoll})});
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(recovered.signal.aborted,true);
    assert.equal(poll.gv,4);
    // Neither permitted recovery discarded the earlier confirmed evidence.
    response=()=>room(7,{game:game(8,{lastRoll:lastRoll(2,'older')})});
    findButton('Resynchronize').emit('click');await tick();
    assert.match(root.textContent,/consistency error.*confirmed.*roll/i);
    assert.equal(await dispatchCommand('ROLL'),false);
});

test('a confirmed checkpoint without a roll cannot acquire a fabricated historical roll',async()=>{
    mount(room(10,{game:game(4,{lastRoll:null,saveStatus:status(4,'SUCCESS')})}));await modulesReady();
    const original=poll;
    response=()=>room(11,{game:game(6,{lastRoll:lastRoll(3,'invented')})});
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(poll,original);
    assert.match(root.textContent,/consistency error.*confirmed.*roll/i);
    response=()=>room(12,{game:game(6,{lastRoll:lastRoll(5,'new-after-checkpoint')})});
    findButton('Reconnect').emit('click');await tick();
    assert.equal(original.signal.aborted,true);
    assert.equal(poll.gv,6);
    assert.equal(findButton('Roll the dice').disabled,false);
});

test('a delayed reconnect ignores only dice confirmations received after dispatch',async()=>{
    const savedRoll=lastRoll(2,'confirmed-first'), latest=lastRoll(5,'confirmed-later');
    for (const contradictPrior of [false,true]) {
        mount(room(10,{game:game(3,{lastRoll:savedRoll,saveStatus:status(3,'SUCCESS')})}));await modulesReady();
        const original=poll;
        let resolve;response=()=>new Promise(r=>resolve=r);
        findButton('Resynchronize').emit('click');
        assert.equal(original.callback(room(12,{game:game(6,{lastRoll:latest,saveStatus:status(6,'SUCCESS')})})),true);
        resolve(room(11,{game:game(4,{lastRoll:contradictPrior?lastRoll(2,'wrong'):savedRoll})}));await tick();
        assert.equal(poll,original);
        assert.equal(original.signal.aborted,false);
        if (contradictPrior) {
            assert.match(root.textContent,/consistency error.*confirmed.*roll/i);
            assert.equal(await dispatchCommand('ROLL'),false);
        } else {
            assert.doesNotMatch(root.textContent,/consistency error/i);
            assert.equal(findButton('Roll the dice').disabled,false);
        }
    }
});

test('ordinary snapshots cannot replace a confirmed roll or poison the next recovery checkpoint',async()=>{
    const savedRoll=lastRoll(2,'confirmed');
    mount(room(10,{game:game(4,{lastRoll:savedRoll,saveStatus:status(4,'SUCCESS')})}));await modulesReady();
    const original=poll;
    const changed={...savedRoll,roll:{...rollDto,regular:6,commonSteps:6,homeSteps:6}};
    assert.equal(original.callback(room(11,{game:game(5,{lastRoll:changed,saveStatus:status(5,'SUCCESS')})})),false);
    assert.equal(original.callback(room(11,{game:game(5,{lastRoll:lastRoll(3,'inserted'),saveStatus:status(5,'SUCCESS')})})),false);
    assert.equal(original.callback(room(11,{game:game(5,{lastRoll:lastRoll(5,'unconfirmed')})})),true);
    response=()=>room(12,{game:game(4,{lastRoll:savedRoll,saveStatus:status(4,'SUCCESS')})});
    findButton('Resynchronize').emit('click');await tick();
    assert.equal(original.signal.aborted,true);
    assert.equal(poll.gv,4);
});

test('archived profiles survive failed writes, refresh and isolated retries',async t=>{
    const {restoreProfileSession}=await import('../../src/Web/static/game.js');
    const previous=Object.getOwnPropertyDescriptor(globalThis,'sessionStorage');
    t.after(()=>{if(previous)Object.defineProperty(globalThis,'sessionStorage',previous);else delete globalThis.sessionStorage;});
    const profileKey='tigger.profileSession.v1',seatKey='tigger.roomSeat.v1',archiveKey='tigger.otherSessions.v1';
    const entry=id=>({receipt:{profile:{profileId:id},token:'profile-'+id},seat:{profileId:id,token:'seat-'+id,code:'ROOM'+id}});
    const a=entry('A'),b=entry('B');
    for(const failed of [profileKey,seatKey,archiveKey]){
        const data=new Map([[archiveKey,JSON.stringify([a,b])]]);
        let blocked=failed;
        Object.defineProperty(globalThis,'sessionStorage',{configurable:true,value:{
            getItem:key=>data.get(key)??null,
            setItem(key,value){if(key===blocked)throw Error('Quota exceeded');data.set(key,value);},
            removeItem:key=>data.delete(key)
        }});
        const reload=()=>new Map(JSON.parse(data.get(archiveKey)).map(item=>[item.receipt.profile.profileId,item]));
        const sessions=reload();
        assert.equal(restoreProfileSession(a.receipt,sessions),false);
        assert.deepEqual([...sessions.values()],[a,b]);
        assert.deepEqual([...reload().values()],[a,b]);
        blocked=null;
        assert.equal(restoreProfileSession(a.receipt,reload()),true);
        assert.deepEqual(JSON.parse(data.get(profileKey)),a.receipt);
        assert.deepEqual(JSON.parse(data.get(seatKey)),a.seat);
        assert.deepEqual([...reload().values()],[b]);
        data.delete(seatKey);data.delete(profileKey);
        assert.equal(restoreProfileSession(b.receipt,reload()),true);
        assert.deepEqual(JSON.parse(data.get(seatKey)),b.seat);
        assert.deepEqual(JSON.parse(data.get(profileKey)),b.receipt);
        assert.equal(reload().size,0);
    }
});

