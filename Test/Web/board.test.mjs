import {test} from 'node:test';
import assert from 'node:assert/strict';
import {renderBoard,showMovePreview,renderDice} from '../../src/Web/static/board.js';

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


const cells=[
    {pathId:'COMMON',index:1,type:'NORMAL',owner:null,questionDifficulty:null,x:.1,y:.1,w:.06,h:.06},
    {pathId:'COMMON',index:2,type:'QUESTION',owner:null,questionDifficulty:'HARD',x:.16,y:.1,w:.06,h:.06},
    {pathId:'RED_HOME',index:1,type:'HOME',owner:'RED',questionDifficulty:null,x:.2,y:.2,w:.06,h:.06}
];
const tokens=[
    {tokenId:1,owner:'RED',state:'COMMON_PATH',pathId:'COMMON',index:1,x:.13,y:.13},
    {tokenId:5,owner:'BLUE',state:'COMMON_PATH',pathId:'COMMON',index:2,x:.19,y:.13},
    {tokenId:2,owner:'RED',state:'FINISHED',pathId:null,index:null,x:.5,y:.5}
];
const move={tokenId:1,path:[{pathId:'COMMON',squareIndex:2}],
    destination:{pathId:'COMMON',squareIndex:2},destinationState:'COMMON_PATH'};
const frame=(more={})=>({gameId:'g',version:1,difficulty:'HARD',phase:'WAITING_FOR_SELECTION',
    activePlayer:'RED',players:[{name:'Alice',color:'RED',finishedTokens:1},{name:'Bob',color:'BLUE',finishedTokens:0}],
    pending:null,paused:false,abandoned:false,allowedCommands:['SELECT_TOKEN'],cells,tokens,legalMoves:[move],...more});
function root(){const doc=makeDocument();const host=doc.createElement('div');doc.body.append(host);return host;}
const token=(host,id)=>descendants(host).find(n=>n.dataset.tokenId===String(id));
const cell=(host,i)=>descendants(host).find(n=>n.dataset.pathId==='COMMON'&&n.dataset.squareIndex===String(i));

test('renders server coordinates and accessible question-square labels',()=>{
    const host=root();renderBoard(host,frame(),{},()=>{});
    assert.equal(cell(host,2).style.left,'16%');
    assert.match(cell(host,2).getAttribute('aria-label'),/QUESTION, HARD/);
    assert.equal(token(host,5).style.left,'19%');
});
test('only legal tokens activate, even when synthetic clicks target disabled buttons',()=>{
    const host=root(),selected=[];renderBoard(host,frame(),{},id=>selected.push(id));
    assert.equal(token(host,1).disabled,false);assert.equal(token(host,5).disabled,true);
    assert.equal(token(host,2).disabled,true);
    token(host,5).emit('click');token(host,2).emit('click');token(host,1).emit('click');
    assert.deepEqual(selected,[1]);
});
test('paused and terminal boards offer no move controls',()=>{
    for(const more of [{paused:true},{phase:'GAME_FINISHED'},{abandoned:true}]){
        const host=root();renderBoard(host,frame(more),{},()=>assert.fail());
        assert.ok(host.querySelectorAll('button').every(n=>n.disabled));
    }
});
test('opponent selection uses only server eligible token identifiers',()=>{
    const host=root(),selected=[];
    renderBoard(host,frame({allowedCommands:['SELECT_OPPONENT_TOKEN'],pending:{actor:'RED',eligibleTokenIds:[5]}}),{},id=>selected.push(id));
    assert.equal(token(host,1).disabled,true);assert.equal(token(host,5).disabled,false);
    token(host,5).emit('click');assert.deepEqual(selected,[5]);
});
test('preview uses authoritative move and clears obsolete highlight',()=>{
    const host=root();renderBoard(host,frame(),{},()=>{});
    showMovePreview(host,{...move,path:[{pathId:'COMMON',squareIndex:1}]});
    assert.equal(cell(host,1).dataset.preview,'false');
    assert.equal(cell(host,2).dataset.preview,'true');
    showMovePreview(host,null);assert.equal(cell(host,2).dataset.preview,'false');
});
test('previous detached tokens cannot dispatch after a new frame',()=>{
    const host=root(),selected=[];renderBoard(host,frame(),{},id=>selected.push(id));
    const stale=token(host,1);
    renderBoard(host,frame({version:2,paused:true}),{},id=>selected.push(id));
    stale.emit('click');assert.deepEqual(selected,[]);
});
test('accessibility palette and distinct token shapes are applied without relying on color',()=>{
    const host=root();renderBoard(host,frame(),{colorMode:'MONOCHROME',highContrast:true,reducedMotion:true},()=>{});
    assert.equal(token(host,1).children[0].style.backgroundColor,'#4b4b4b');
    assert.notEqual(token(host,1).children[0].style.clipPath,token(host,5).children[0].style.clipPath);
    assert.match(host.textContent,/Alice.*current turn/);
    assert.ok(descendants(host).some(n=>n.dataset.active==='true'&&n.dataset.motion==='false'));
});
test('focus returns to still selectable token on a new snapshot',()=>{
    const host=root();renderBoard(host,frame(),{},()=>{});
    token(host,1).focus();renderBoard(host,frame({version:2}),{},()=>{});
    assert.equal(host.ownerDocument.activeElement,token(host,1));
});
test('dice display exactly the authoritative faces and respect reduced motion',()=>{
    const host=root();renderDice(host,{regular:5,multiplier:2,kind:'SPECIAL',commonSteps:10,homeSteps:5},true);
    const faces=descendants(host).filter(n=>n.className==='bonus-die');
    assert.equal(faces.length,2);
    assert.equal(faces[0].children.filter(n=>n.dataset.visible==='true').length,5);
    assert.equal(faces[1].children.filter(n=>n.dataset.visible==='true').length,2);
    assert.equal(faces[0].dataset.motion,'false');
    assert.match(host.textContent,/Common steps: 10/);
});
test('null roll removes any previous dice without inventing a face',()=>{
    const host=root();renderDice(host,{regular:6,multiplier:null,kind:'NORMAL',commonSteps:6,homeSteps:6});
    renderDice(host,null);assert.match(host.textContent,/Roll the dice/);
    assert.ok(!descendants(host).some(n=>n.className==='bonus-die'));
});

test('question difficulty, SAFE and surprise use the desktop colors and arrows follow orientation',()=>{
    const host=root();
    const types=[
        ['QUESTION','EASY',null,'#75d98e','?E'],['QUESTION','MEDIUM',null,'#ffe271','?M'],
        ['QUESTION','HARD',null,'#df5656','?H'],['SAFE',null,null,'#b7e0bc','★'],
        ['SURPRISE',null,null,'#d1b2f2','!'],['ARROW',null,'RED','#edbcbf','→']
    ];
    const squares=types.map(([type,questionDifficulty,owner],index)=>({
        pathId:'COMMON',index,type,questionDifficulty,owner,x:.1+index*.08,y:.1,w:.06,h:.06}));
    renderBoard(host,frame({cells:squares}),{},()=>{});
    types.forEach(([, , , color,mark],i)=>{
        assert.equal(cell(host,i).style.backgroundColor,color);
        assert.equal(cell(host,i).textContent,mark);
    });
    renderBoard(host,frame({difficulty:'EASY',cells:squares}),{},()=>{});
    assert.equal(cell(host,5).textContent,'↑');
});
test('all levels show four castles at desktop geometry, with names and default avatar fallback',()=>{
    for(const [difficulty,grid] of [['EASY',15],['MEDIUM',17],['HARD',19]]){
        const host=root();
        const players=[{name:'Alice',color:'RED',finishedTokens:0,avatarId:'fox',tokenStyle:'star'},
            {name:'Bob',color:'BLUE',finishedTokens:0,avatarId:'unsupported',tokenStyle:'old-style'}];
        renderBoard(host,frame({difficulty,players}),{},()=>{});
        const castles=descendants(host).filter(n=>n.className==='bonus-castle');
        assert.equal(castles.length,4);
        const red=castles.find(n=>n.dataset.castleColor==='RED');
        assert.ok(Math.abs(parseFloat(red.style.left)/100-(.5-7.35/grid))<1e-10);
        assert.ok(Math.abs(parseFloat(red.style.top)/100-(.5+((difficulty==='EASY'?5:-5)-2.35)/grid))<1e-10);
        assert.match(red.getAttribute('aria-label'),/Alice, avatar fox/);
        assert.match(castles.find(n=>n.dataset.castleColor==='GREEN').textContent,/Not playing/);
        assert.equal(token(host,1).children[0].dataset.tokenStyle,'star');
        assert.match(token(host,1).getAttribute('aria-label'),/avatar fox, token style star/);
        assert.equal(token(host,5).children[0].dataset.tokenStyle,'default');
        assert.match(token(host,5).getAttribute('aria-label'),/avatar default/);
    }
});
test('hard logical finish cell highlights the correct triangle instead of a square',()=>{
    const host=root(), dest={pathId:'HOME_RED',squareIndex:5};
    const finalCell={pathId:'HOME_RED',index:5,type:'HOME',owner:'RED',x:.43,y:.47,w:.05,h:.05};
    const finishing={...move,path:[dest],destination:dest};
    renderBoard(host,frame({cells:[...cells,finalCell],legalMoves:[finishing]}),{},()=>{});
    const triangles=descendants(host).filter(n=>n.className==='bonus-finish');
    assert.equal(triangles.length,4);
    assert.ok(!descendants(host).some(n=>n.dataset.pathId==='HOME_RED'&&n.dataset.squareIndex==='5'));
    showMovePreview(host,finishing);
    assert.equal(triangles.find(n=>n.dataset.finishColor==='RED').dataset.preview,'true');
    assert.equal(triangles.find(n=>n.dataset.finishColor==='BLUE').dataset.preview,'false');
});
test('read-only token controls have no focus keys, callbacks or move previews',()=>{
    const host=root();renderBoard(host,frame());
    assert.ok(host.querySelectorAll('button').every(n=>n.disabled&&n.tabIndex===-1&&n.dataset.focusKey===undefined));
    showMovePreview(host,move);assert.equal(cell(host,2).dataset.preview,'false');
});
test('dice animation distinguishes stable events even when consecutive values match',()=>{
    const host=root(),roll={regular:6,multiplier:null,kind:'NORMAL',commonSteps:6,homeSteps:6};
    const motion=()=>descendants(host).find(n=>n.className==='bonus-die').dataset.motion;
    renderDice(host,roll,false,{gameId:'g',eventId:1});assert.equal(motion(),'true');
    renderDice(host,roll,false,{gameId:'g',eventId:1});assert.equal(motion(),'false');
    renderDice(host,roll,false,{gameId:'g',eventId:2});assert.equal(motion(),'true');
    renderDice(host,roll,false,{gameId:'other',eventId:2,settled:true});assert.equal(motion(),'false');
    renderDice(host,roll,true,{gameId:'other',eventId:3});assert.equal(motion(),'false');
});

for(const [difficulty,kind,label] of [['MEDIUM','NORMAL','Boost'],['HARD','NORMAL','UltraBoost'],
    ['MEDIUM','SPECIAL','UltraBoost'],[undefined,'NORMAL','Multiplier']]){
    test('dice label and accessible pips: '+difficulty+' '+kind,()=>{
        const host=root();
        for(let value=1;value<=6;value++){
            renderDice(host,{regular:value,multiplier:value,kind,commonSteps:20,homeSteps:4},true,
                {diceDifficulty:difficulty,eventId:value});
            const faces=descendants(host).filter(n=>n.className==='bonus-die');
            assert.equal(faces.length,2);
            for(const face of faces)assert.equal(face.children.filter(n=>n.dataset.visible==='true').length,value);
            assert.equal(faces[1].getAttribute('aria-label'),label+': '+value);
            assert.ok(host.textContent.includes(label+': '+value));
            assert.match(host.textContent,/Common steps: 20 · Home steps: 4/);
        }
        renderDice(host,{regular:3,multiplier:null,kind:'NORMAL',commonSteps:3,homeSteps:3},true,
            {diceDifficulty:'EASY'});
        assert.equal(descendants(host).filter(n=>n.className==='bonus-die').length,1);
    });
}

test('a single ordered roster shows authoritative progress and pending actor',()=>{
    const host=root();
    for (const count of [0,1,2,3,4,undefined,-1,5]) {
        const players=[{name:'Alex',color:'RED',kind:'BOT',avatarId:'fox',finishedTokens:count},
            {name:'Alex',color:'BLUE',kind:'HUMAN',avatarId:'owl',finishedTokens:2}];
        renderBoard(host,frame({players,pending:{actor:'BLUE'}}),{});
        const cards=descendants(host).filter(n=>n.className==='bonus-board-player');
        assert.equal(cards.length,2);
        assert.equal(cards[0].children[0].src,'/avatars/fox.png');
        assert.match(cards[0].textContent,/RED · Bot/);
        assert.match(cards[1].textContent,/BLUE · Human.*current turn/);
        assert.equal(cards[1].getAttribute('aria-current'),'true');
        assert.equal(cards[0].dataset.active,'false');
        if (count>=0 && count<=4) {
            assert.ok(cards[0].textContent.includes('●'.repeat(count)+'○'.repeat(4-count)));
            assert.ok(cards[0].textContent.includes(count+'/4 finished'));
        } else assert.match(cards[0].textContent,/unavailable/);
    }
    for (const status of [{paused:true},{abandoned:true},{phase:'GAME_FINISHED'}]) {
        renderBoard(host,frame(status),{});
        assert.doesNotMatch(host.textContent,/current turn/);
    }
});
