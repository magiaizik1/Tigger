// Node 22+ : node --test Test/Web/extras.review.test.mjs
// Lightweight DOM/timer fixture: tests real extras.js and shared view modules
// without browser layout or a live HTTP server. A real browser smoke test is still required.
import assert from 'node:assert/strict';
import test from 'node:test';
import {mountPractice, mountTournament, mountTutorial, renderAchievements} from '../../src/Web/static/extras.js';

const uuid = n => '00000000-0000-4000-8000-' + String(n).padStart(12,'0');
class Element {
    constructor(tag, doc) {
        this.tagName = tag.toUpperCase(); this.ownerDocument = doc;
        this.children = []; this.dataset = {}; this.attrs = {}; this.events = {};
        this._text = ''; this._disabled = false; this.value = '';
        this.style = {setProperty(name, value) { this[name] = value; }};
    }
    set disabled(value) {
        this._disabled = !!value;
        // Model browser behavior: disabling the focused control causes blur.
        if (value && this.ownerDocument.blurOnDisable && this.ownerDocument.activeElement === this)
            this.ownerDocument.activeElement = this.ownerDocument.body;
    }
    get disabled() { return this._disabled; }
    set textContent(value) { this.replaceChildren(); this._text = String(value); }
    get textContent() { return this._text + this.children.map(n => n.textContent).join(''); }
    append(...nodes) { for (const n of nodes) { n.remove(); n.parent = this; this.children.push(n); } }
    replaceChildren(...nodes) {
        if (this.children.some(n => n.contains(this.ownerDocument.activeElement)))
            this.ownerDocument.activeElement = this.ownerDocument.body;
        this.children.forEach(n => {n.parent = null;}); this.children = []; this._text = '';
        this.append(...nodes);
    }
    remove() {
        if (!this.parent) return;
        if (this.contains(this.ownerDocument.activeElement)) this.ownerDocument.activeElement = this.ownerDocument.body;
        this.parent.children = this.parent.children.filter(n => n !== this); this.parent = null;
    }
    contains(node) { return node === this || this.children.some(n => n.contains(node)); }
    get isConnected() { return this.ownerDocument.documentElement.contains(this); }
    setAttribute(key, value) { this.attrs[key] = String(value); }
    getAttribute(key) { return this.attrs[key] ?? null; }
    removeAttribute(key) { delete this.attrs[key]; }
    addEventListener(name, fn) { (this.events[name] ??= new Set()).add(fn); }
    removeEventListener(name, fn) { this.events[name]?.delete(fn); }
    focus() { if (!this.disabled) this.ownerDocument.activeElement = this; }
    async fire(name) {
        for (const fn of this.events[name] ?? []) await fn({preventDefault(){}, target:this});
    }
    querySelectorAll(selector) {
        const match = node => selector.split(',').some(raw => {
            const key = raw.trim();
            if (key.startsWith('[data-')) {
                const camel = key.slice(6,-1).replace(/-([a-z])/g,(_,c)=>c.toUpperCase());
                return Object.hasOwn(node.dataset,camel);
            }
            if (key === '[tabindex]') return node.tabIndex !== undefined;
            if (key.startsWith('.')) return (node.className ?? '').split(' ').includes(key.slice(1));
            return node.tagName.toLowerCase() === key;
        });
        return this.children.flatMap(node => [...(match(node)?[node]:[]), ...node.querySelectorAll(selector)]);
    }
    querySelector(selector) { return this.querySelectorAll(selector)[0] ?? null; }
}
function fixture({blurOnDisable = true} = {}) {
    const doc = {
        blurOnDisable,
        visibilityState:'visible', defaultView:{location:{href:'http://localhost:8080/'},confirm:()=>true},
        createElement(tag){return new Element(tag,this);},
        getElementById(id){return this.documentElement.querySelectorAll('style').find(n=>n.id===id);}
    };
    doc.documentElement = new Element('html',doc);
    doc.head = new Element('head',doc); doc.body = new Element('body',doc);
    doc.documentElement.append(doc.head,doc.body); doc.activeElement = doc.body;
    const root = doc.createElement('main'); doc.body.append(root);
    globalThis.document = doc;
    for (const key of ['localStorage','sessionStorage']) Object.defineProperty(globalThis,key,{
        configurable:true,value:new class {
            data = new Map();
            getItem(key){return this.data.get(key)??null;}
            setItem(key,value){this.data.set(key,String(value));}
            removeItem(key){this.data.delete(key);}
        }
    });
    const settle = async () => {for(let i=0;i<12;i++) await Promise.resolve();};
    const find = name => {
        const node = root.querySelectorAll('button').find(n=>n.textContent===name);
        assert.ok(node,'Missing '+name+' in '+root.textContent); return node;
    };
    const click = async name => {
        const node=find(name); assert.equal(node.disabled,false,name+' disabled'); node.focus();
        await node.fire('click');
        if (node.type==='submit') {
            let form=node.parent; while(form && form.tagName!=='FORM')form=form.parent;
            await form.fire('submit');
        }
        await settle();
    };
    return {root,doc,find,click,settle};
}
const player = n => ({profileId:uuid(n), name:'Player '+n, avatarId:'default',
    tokenStyle:'default', preferredTopics:['REQUIREMENTS']});
const topics = [{id:'REQUIREMENTS',label:'Requirements',available:true}];
const fail = (status,errorCode) => Object.assign(new Error('fixture failure'), {name:'ApiError',status,errorCode});
const question = {id:5,topic:'REQUIREMENTS',difficulty:'EASY',text:'Question?',options:['One','Two','Three','Four']};

test('a pending selection survives setup, remount and storage reload, then clears after confirmation', async () => {
    const f=fixture(), profile=player(1), sessionId=uuid(7);
    let snapshot={sessionId,questionNumber:1,total:1,question,lastAnswer:null,lastAnswerEventId:null,
        finished:false,correct:0,topics:['REQUIREMENTS']}, tries=[];
    const api={async request(path,method='GET',body=null){
        if(path==='/api/profile') return profile;
        if(path==='/api/topics') return topics;
        if(path==='/api/practice' || path==='/api/practice/'+sessionId) return snapshot;
        if(path==='/api/practice/'+sessionId+'/answer'){
            tries.push(body.answerIndex);
            if(tries.length===1) throw fail(503,'HTTP_503');
            assert.equal(body.answerIndex,0,'server frozen answer must be retried');
            snapshot={...snapshot,lastAnswer:{questionId:5,selectedIndex:0,correctIndex:0,
                correct:true,movementDelta:0},lastAnswerEventId:uuid(8),correct:1};
            return snapshot;
        }
        throw Error('unexpected '+path);
    }};
    let handle=mountPractice(f.root,api);
    try {
        await f.settle(); await f.click('Start practice'); await f.click('A. One');
        assert.deepEqual(tries,[0]); assert.equal(f.find('B. Two').disabled,true);
        assert.ok(f.doc.activeElement === f.find('A. One'), 'Expected focus on A. One');
        await f.click('Practice setup'); await f.click('Resume last practice');
        assert.equal(f.find('A. One').disabled,false); assert.equal(f.find('B. Two').disabled,true);
        handle.destroy(); f.root.replaceChildren();
        // Separate module instance simulates page reload: no module-memory pending answer.
        const reload=await import('../../src/Web/static/extras.js?reviewReload');
        handle=reload.mountPractice(f.root,api);
        await f.settle(); await f.click('Resume last practice');
        assert.equal(f.find('B. Two').disabled,true);
        await f.click('A. One'); assert.deepEqual(tries,[0,0]);
        assert.match(f.root.textContent,/Correct!/);
        assert.ok(f.doc.activeElement === f.find('Finish practice'), 'Expected focus on Finish practice');
        assert.equal(sessionStorage.getItem('tigger.practice.pending.'+profile.profileId),null);
    } finally {handle.destroy();}
});

function fakeTimers() {
    const oldSet=globalThis.setTimeout, oldClear=globalThis.clearTimeout;
    const tasks=new Map();let id=0;
    globalThis.setTimeout=(fn,ms)=>{const key=++id;tasks.set(key,{fn,ms});return key;};
    globalThis.clearTimeout=key=>tasks.delete(key);
    return {delay:()=>tasks.values().next().value?.ms,
        async tick(){const entry=tasks.entries().next().value;assert.ok(entry,'no scheduled poll');
            tasks.delete(entry[0]);await entry[1].fn();},
        count:()=>tasks.size,
        restore(){globalThis.setTimeout=oldSet;globalThis.clearTimeout=oldClear;}};
}
const tid=uuid(20);
function tournament(entrants, roomCode=null) {
    return {tournamentId:tid,status:'IN_PROGRESS',difficulty:'MEDIUM',mode:'ONLINE',
        hostProfileId:entrants[0].profileId,entrants,finalRanking:[],matches:[
            {matchId:uuid(21),profileIds:[entrants[0].profileId,entrants[1].profileId],
                gameId:null,roomCode,ranking:[],finished:false},
            {matchId:uuid(22),profileIds:[entrants[2].profileId,entrants[3].profileId],
                gameId:null,roomCode:null,ranking:[],finished:false}]};
}
async function openTournament(f,api) {
    sessionStorage.setItem('tigger.tournament.id.'+player(1).profileId,JSON.stringify(tid));
    const handle=mountTournament(f.root,api);
    await f.settle();await f.click('Open tournament');return handle;
}

test('transient poll errors back off, resume without manual refresh, and stop on access loss', async()=>{
    const f=fixture(),clock=fakeTimers(),entrants=[1,2,3,4].map(player);
    let calls=0,handle;
    const api={async request(path){
        if(path==='/api/profile')return entrants[0];
        assert.equal(path,'/api/tournaments/'+tid);
        calls++;
        if(calls===1)return tournament(entrants);
        if(calls===2 || calls===3)throw fail(503,'TIMEOUT');
        if(calls===4)return tournament(entrants,'ABC123');
        throw fail(403,'FORBIDDEN');
    }};
    try {
        handle=await openTournament(f,api);
        assert.equal(clock.delay(),6000);
        const focused=f.find('Refresh tournament');focused.focus();
        await clock.tick();assert.equal(clock.delay(),12000);
        assert.equal(focused.disabled,false);assert.equal(f.doc.activeElement,focused);
        await clock.tick();assert.equal(clock.delay(),24000);
        await clock.tick();assert.equal(clock.delay(),6000);
        assert.match(f.root.textContent,/Room code: ABC123/);
        assert.ok(f.doc.activeElement === f.find('Refresh tournament'), 'Expected focus on Refresh tournament');
        await clock.tick();assert.equal(clock.count(),0);
        assert.match(f.root.textContent,/access was lost/i);
    } finally{handle?.destroy();clock.restore();}
});

test('foreground refresh restores focus after blur; pending silent poll does not disable controls or overwrite a newer foreground response',async()=>{
    const f=fixture(),clock=fakeTimers(),entrants=[1,2,3,4].map(player);
    let calls=0,handle,resolvePoll;
    const api={async request(path){
        if(path==='/api/profile')return entrants[0];
        assert.equal(path,'/api/tournaments/'+tid);
        calls++;
        if(calls===1 || calls===2)return tournament(entrants);
        if(calls===3)return new Promise(resolve=>{resolvePoll=resolve;});
        return tournament(entrants,'NEW123');
    }};
    try {
        handle=await openTournament(f,api);
        await f.click('Refresh tournament');
        assert.ok(f.doc.activeElement === f.find('Refresh tournament'), 'Expected focus on Refresh tournament');
        const pending=clock.tick();await f.settle();
        const button=f.find('Refresh tournament');
        assert.equal(button.disabled,false);
        assert.equal(f.doc.activeElement,button);
        await f.click('Refresh tournament');
        assert.match(f.root.textContent,/Room code: NEW123/);
        assert.ok(f.doc.activeElement === f.find('Refresh tournament'), 'Expected focus on Refresh tournament');
        resolvePoll(tournament(entrants,'OLD123'));await pending;
        assert.match(f.root.textContent,/Room code: NEW123/);
        assert.doesNotMatch(f.root.textContent,/OLD123/);
        assert.equal(clock.count(),1);
        handle.destroy();assert.equal(clock.count(),0);
    } finally{handle?.destroy();clock.restore();}
});

test('poll backoff is capped and finished tournaments stop scheduling',async()=>{
    const f=fixture(),clock=fakeTimers(),entrants=[1,2,3,4].map(player);
    let calls=0,handle;
    const final={...tournament(entrants),status:'FINISHED',
        finalRanking:[uuid(1),uuid(3),uuid(2),uuid(4)],matches:[
            {matchId:uuid(21),profileIds:[uuid(1),uuid(2)],gameId:uuid(31),roomCode:null,ranking:[uuid(1),uuid(2)],finished:true},
            {matchId:uuid(22),profileIds:[uuid(3),uuid(4)],gameId:uuid(32),roomCode:null,ranking:[uuid(3),uuid(4)],finished:true},
            {matchId:uuid(23),profileIds:[uuid(1),uuid(3)],gameId:uuid(33),roomCode:null,ranking:[uuid(1),uuid(3)],finished:true}
        ]};
    const api={async request(path){
        if(path==='/api/profile')return entrants[0];
        if(++calls===1)return tournament(entrants);
        if(calls<=6)throw fail(503,'TIMEOUT');
        return final;
    }};
    try {
        handle=await openTournament(f,api);
        for(const delay of [12000,24000,48000,60000,60000]){
            await clock.tick();assert.equal(clock.delay(),delay);
        }
        await clock.tick();assert.equal(clock.count(),0);
        assert.match(f.root.textContent,/Final ranking/);
    } finally{handle?.destroy();clock.restore();}
});

for (const blurOnDisable of [true, false]) test('tutorial restores focus for retry and confirmed feedback (blur on disable: '+blurOnDisable+')', async () => {
    const f = fixture({blurOnDisable}), profile = player(98), tutorialId = uuid(98);
    const frame = {
        gameId: uuid(99), version: 1, difficulty:'EASY',
        players:[], cells:[], tokens:[], legalMoves:[], ranking:[],
        activePlayer:'RED', allowedCommands:['ANSWER'],
        pending:{actor:'RED', question}
    };
    const receipt = {
        tutorialId,
        state:{step:'QUESTION', instruction:'Choose an answer', completed:false},
        demoSnapshot:frame
    };
    let attempts = 0;
    const api = {async request(path,method,body) {
        if (path === '/api/profile') return profile;
        if (path === '/api/tutorial/start') return receipt;
        if (path === '/api/tutorial/step') {
            assert.equal(body.expectedVersion,frame.version);
            if (++attempts === 1) throw fail(400,'REJECTED');
            return {...receipt, demoSnapshot:{...frame, version:2,
                allowedCommands:['ACK'],
                lastAnswer:{questionId:5,selectedIndex:0,correctIndex:0,
                    correct:true,movementDelta:0}}};
        }
        throw Error('unexpected ' + path);
    }};
    const handle = mountTutorial(f.root,api);
    try {
        await f.settle();
        await f.click('Start tutorial');
        await f.click('A. One');
        assert.ok(f.doc.activeElement === f.find('A. One'), 'Expected focus on A. One');
        await f.click('A. One');
        assert.ok(f.doc.activeElement === f.find('Next'), 'Expected focus on Next');
    } finally {
        handle.destroy();
    }
});

// Some environments retain focus on a disabled element until it is removed.
// The generic restoration then uses the heading as a fallback.
test('practice focuses Next and Finish even when disabling an answer retains focus until redraw', async () => {
    const f = fixture({blurOnDisable:false}), profile = player(101), sessionId = uuid(102);
    let snapshot = {sessionId,questionNumber:1,total:2,question,lastAnswer:null,lastAnswerEventId:null,
        finished:false,correct:0,topics:['REQUIREMENTS']};
    const api = {async request(path,method,body) {
        if (path === '/api/profile') return profile;
        if (path === '/api/topics') return topics;
        if (path === '/api/practice') return snapshot;
        if (path.endsWith('/answer')) {
            assert.equal(body.questionNumber,snapshot.questionNumber);
            snapshot = {...snapshot, lastAnswer:{questionId:5,selectedIndex:0,correctIndex:0,
                correct:true,movementDelta:0},lastAnswerEventId:uuid(102+snapshot.questionNumber),
                correct:snapshot.questionNumber};
            return snapshot;
        }
        if (path.endsWith('/next')) {
            snapshot = {...snapshot,questionNumber:2,lastAnswer:null,lastAnswerEventId:null};
            return snapshot;
        }
        throw Error('unexpected '+path);
    }};
    const handle = mountPractice(f.root,api);
    try {
        await f.settle();
        await f.click('Start practice');
        await f.click('A. One');
        assert.ok(f.doc.activeElement === f.find('Next'), 'Expected focus on Next');
        await f.click('Next');
        await f.click('A. One');
        assert.ok(f.doc.activeElement === f.find('Finish practice'), 'Expected focus on Finish practice');
    } finally { handle.destroy(); }
});

test('answer completion does not steal focus moved outside the practice screen during the request', async () => {
    const f = fixture({blurOnDisable:false}), profile = player(105), sessionId = uuid(106);
    const snapshot = {sessionId,questionNumber:1,total:1,question,lastAnswer:null,lastAnswerEventId:null,
        finished:false,correct:0,topics:['REQUIREMENTS']};
    let resolveAnswer;
    const api = {async request(path) {
        if (path === '/api/profile') return profile;
        if (path === '/api/topics') return topics;
        if (path === '/api/practice') return snapshot;
        if (path.endsWith('/answer')) return new Promise(resolve => {resolveAnswer = resolve;});
        throw Error('unexpected '+path);
    }};
    const handle = mountPractice(f.root,api);
    try {
        await f.settle();
        await f.click('Start practice');
        const choice = f.find('A. One');
        choice.focus();
        const answering = choice.fire('click');
        await f.settle();
        assert.equal(typeof resolveAnswer,'function');
        const outside = f.doc.createElement('button');
        f.doc.body.append(outside);
        outside.focus();
        resolveAnswer({...snapshot,lastAnswer:{questionId:5,selectedIndex:0,correctIndex:0,
            correct:true,movementDelta:0},lastAnswerEventId:uuid(107),correct:1});
        await answering;
        await f.settle();
        assert.ok(f.doc.activeElement === outside, 'Expected focus to stay outside');
        assert.equal(f.find('Finish practice').disabled,false);
    } finally { handle.destroy(); }
});

test('missing match room preserves tournament membership after authoritative refresh', async()=>{
    const f=fixture(),clock=fakeTimers(),entrants=[1,2,3,4].map(player);
    let handle, reads=0, joins=0;
    const key='tigger.tournament.id.'+player(1).profileId;
    const api={async request(path){
        if(path==='/api/profile')return entrants[0];
        if(path==='/api/rooms/ABC123/join'){joins++;throw fail(404,'NOT_FOUND');}
        assert.equal(path,'/api/tournaments/'+tid);
        reads++;
        return reads===1?tournament(entrants,'ABC123'):tournament(entrants,'NEW123');
    }};
    try {
        handle=await openTournament(f,api);
        await f.click('Join match');
        assert.equal(joins,1);
        assert.equal(reads,2);
        assert.equal(JSON.parse(sessionStorage.getItem(key)),tid);
        assert.match(f.root.textContent,/Room code: NEW123/);
        assert.match(f.root.textContent,/tournament remains accessible/i);
        assert.doesNotMatch(f.root.textContent,/access was lost/i);
        assert.equal(clock.count(),1);
    } finally {handle?.destroy();clock.restore();}
});

test('room failure discards bracket only after the tournament endpoint confirms access loss', async()=>{
    const f=fixture(),clock=fakeTimers(),entrants=[1,2,3,4].map(player);
    let handle, reads=0;
    const key='tigger.tournament.id.'+player(1).profileId;
    const api={async request(path){
        if(path==='/api/profile')return entrants[0];
        if(path==='/api/rooms/ABC123/join')throw fail(403,'FORBIDDEN');
        assert.equal(path,'/api/tournaments/'+tid);
        if(++reads===1)return tournament(entrants,'ABC123');
        throw fail(403,'FORBIDDEN');
    }};
    try {
        handle=await openTournament(f,api);
        await f.click('Join match');
        assert.equal(reads,2);
        assert.equal(sessionStorage.getItem(key),null);
        assert.match(f.root.textContent,/access was lost/i);
        assert.equal(clock.count(),0);
    } finally {handle?.destroy();clock.restore();}
});

test('profile avatar and token style preview, save and remount use the server receipt',async()=>{
    const f=fixture();let profile=player(1), writes=0, received;
    const token='a'.repeat(48);
    const api={getProfileSession:()=>({profile,token}),async request(path,method,body){
        if(path==='/api/profile'&&method==='PUT'){
            assert.equal(body.profileId,profile.profileId);
            assert.equal(body.avatarId,'fox');assert.equal(body.tokenStyle,'ring');
            profile={...profile,...body};writes++;return profile;
        }
        if(path==='/api/profile')return profile;
        if(path==='/api/topics')return topics;
        if(path==='/api/profile/achievements')return [];
        throw Error('unexpected '+path);
    }};
    const {mountProfile}=await import('../../src/Web/static/extras.js');
    let handle=mountProfile(f.root,api,r=>{received=r;});
    try{
        await f.settle();
        const avatar=f.root.querySelectorAll('select').find(n=>n.name==='avatarId');
        const style=f.root.querySelectorAll('select').find(n=>n.name==='tokenStyle');
        avatar.value='fox';style.value='ring';await avatar.fire('change');await style.fire('change');
        assert.match(f.root.textContent,/Fox.*Ring/i);
        assert.equal(f.root.querySelector('.extras-preview').querySelector('img').src,'/avatars/fox.png');
        await f.click('Save changes');assert.equal(writes,1);assert.equal(received.profile.avatarId,'fox');
        handle.destroy();handle=mountProfile(f.root,api);await f.settle();
        assert.equal(f.root.querySelectorAll('select').find(n=>n.name==='tokenStyle').value,'ring');
    }finally{handle.destroy();}
});

test('tutorial back and skip use only the isolated demo endpoints',async()=>{
    const f=fixture(),profile=player(1),calls=[];let version=0;
    const receipt=step=>({tutorialId:uuid(99),state:{step,instruction:'Demo only',completed:step==='ACCESSIBILITY'},
        demoSnapshot:{gameId:uuid(101),version:version++,difficulty:'EASY',players:[],cells:[],tokens:[],legalMoves:[],allowedCommands:[],ranking:[]}});
    const api={async request(path,method,body){
        calls.push(path);
        if(path==='/api/profile')return profile;
        if(path==='/api/tutorial/start')return receipt('ROLL');
        if(path==='/api/tutorial/step'){
            assert.equal(body.tutorialId,uuid(99));assert.equal(body.command,null);
            return receipt(body.navigation==='BACK'?'SETUP':'ACCESSIBILITY');
        }
        throw Error('unexpected '+path);
    }};
    const handle=mountTutorial(f.root,api);
    try{
        await f.settle();await f.click('Start tutorial');await f.click('Back');
        assert.match(f.root.textContent,/Step 1 of 9/);
        await f.click('Skip tutorial');assert.match(f.root.textContent,/Tutorial ended/);
        assert.deepEqual(calls,['/api/profile','/api/tutorial/start','/api/tutorial/step','/api/tutorial/step']);
    }finally{handle.destroy();}
});

for(const count of [5,8])test('tournament renders authoritative entrants and bye for '+count+' players',async()=>{
    const f=fixture(),clock=fakeTimers(),entrants=Array.from({length:count},(_,i)=>player(i+1));
    const value=tournament(entrants);
    value.matches=Array.from({length:Math.floor(count/2)},(_,i)=>({
        matchId:uuid(30+i),profileIds:[entrants[2*i].profileId,entrants[2*i+1].profileId],
        gameId:null,roomCode:null,ranking:[],finished:false}));
    if(count===5)value.matches.push({matchId:uuid(50),profileIds:[entrants[4].profileId],gameId:null,
        roomCode:null,ranking:[entrants[4].profileId],finished:true});
    let handle;
    try{
        handle=await openTournament(f,{async request(path){return path==='/api/profile'?entrants[0]:value;}});
        assert.match(f.root.textContent,new RegExp('Entrants \\('+count+'/8\\)'));
        if(count===5)assert.match(f.root.textContent,/Bye.*Player 5/);
        else assert.doesNotMatch(f.root.textContent,/Bye/);
    }finally{handle?.destroy();clock.restore();}
});

test('tutorial displays the recorded Boost rather than guessing from the multiplier',async()=>{
    const f=fixture();
    const frame={gameId:uuid(101),version:1,difficulty:'MEDIUM',players:[],cells:[],tokens:[],
        legalMoves:[],allowedCommands:[],ranking:[],lastRoll:{eventId:uuid(90),diceDifficulty:'MEDIUM',
        roll:{regular:3,multiplier:2,kind:'NORMAL',commonSteps:6,homeSteps:3}}};
    const handle=mountTutorial(f.root,{async request(path){
        if(path==='/api/profile')return player(1);
        if(path==='/api/tutorial/start')return {tutorialId:uuid(99),state:{step:'ROLL',instruction:'Demo',completed:false},demoSnapshot:frame};
        throw Error(path);
    }});
    try{await f.settle();await f.click('Start tutorial');assert.match(f.root.textContent,/Boost: 2/);}
    finally{handle.destroy();}
});

test('earned cards reflect only supplied records, including empty and repeated renders',()=>{
    const {root}=fixture();
    for (const n of [0,1,5,0]) {
        const awards=Array.from({length:n},(_,i)=>({name:'Award '+i,
            description:'A long description '.repeat(20),earnedAt:'2026-12-21T00:00:00Z'}));
        renderAchievements(root,awards);
        assert.equal(root.querySelectorAll('.extras-card').length,n);
        assert.equal(root.querySelectorAll('.award-mark').length,n);
        assert.equal(root.querySelectorAll('time').length,n);
        assert.equal(root.textContent.includes('No achievements earned yet.'),n===0);
    }
});

test('explicit creation never loads or edits the active profile',async()=>{
    const f=fixture(),calls=[];
    const {mountProfile}=await import('../../src/Web/static/extras.js');
    const handle=mountProfile(f.root,{request:async path=>{calls.push(path);return player(1);}},
        ()=>{}, {create:true});
    try {
        await f.settle();
        assert.deepEqual(calls,[]);
        assert.match(f.root.textContent,/Create profile/);
        assert.doesNotMatch(f.root.textContent,/Save changes/);
    } finally {handle.destroy();}
});
