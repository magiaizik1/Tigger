import {avatarImage, avatarId} from './avatar.js';
// Board and dice presentation: the server owns every position and legal action.
const boards = new WeakMap();
const diceEvents = new WeakMap();
const palette = {
    STANDARD: ['#edbcbf','#bacbed','#b5dcc5','#f4e5b2'],
    PROTAN: ['#d55e00','#0072b2','#009e73','#f0e442'],
    DEUTAN: ['#e69f00','#0072b2','#cc79a7','#56b4e9'],
    TRITAN: ['#d55e00','#009e73','#cc79a7','#f0e442'],
    MONOCHROME: ['#4b4b4b','#858585','#bdbdbd','#f2f2f2']
};
const colors = ['RED','BLUE','GREEN','YELLOW'];
const marks = {RED:'●',BLUE:'■',GREEN:'▲',YELLOW:'◆'};
const symbols = {SAFE:'★',SURPRISE:'!'};
const tokenStyles = new Set(['star','diamond','ring','stripe','shield']);
const avatar = player => avatarId(player?.avatarId);
const tokenStyle = player => tokenStyles.has(player?.tokenStyle) ? player.tokenStyle : 'default';
const styleMarks = {star:'★',diamond:'◇',ring:'○',stripe:'≋',shield:'⬟'};
const gridSize = difficulty => ({EASY:15,MEDIUM:17,HARD:19}[difficulty] ?? 15);
function arrow(color,difficulty) {
    return (difficulty === 'EASY' ? {RED:'↑',GREEN:'→',YELLOW:'↓',BLUE:'←'} :
        {RED:'→',GREEN:'↓',YELLOW:'←',BLUE:'↑'})[color] ?? '→';
}
const positionKey = (pathId,index) => JSON.stringify([pathId,index]);
const unit = number => Number.isFinite(number) && number >= 0 && number <= 1;
const percent = number => (number * 100) + '%';

function element(parent, tag, className, text) {
    const node = parent.ownerDocument.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = text;
    parent.append(node);
    return node;
}
function playerColor(color, mode) {
    const i = colors.indexOf(color);
    return i < 0 ? '#a19bad' : (palette[mode] || palette.STANDARD)[i];
}
function installStyle(doc) {
    if (!doc.head || doc.getElementById('tigger-board-style')) return;
    const style = doc.createElement('style');
    style.id = 'tigger-board-style';
    style.textContent = `
.bonus-board {position:relative;aspect-ratio:1/1;width:100%;min-width:280px;
  overflow:hidden;isolation:isolate;box-sizing:border-box;border:2px solid #80664a;
  border-radius:.55rem;background:#19243b;color:#fbf2db}
.bonus-board[data-high-contrast="true"] {background:#000;border-color:#fff}
.bonus-castle {position:absolute;box-sizing:border-box;border:2px solid #80664a;border-radius:.3rem;
  text-align:center;color:#202a39;display:flex;flex-direction:column;justify-content:space-between;
  font-size:clamp(.42rem,1.3vw,.8rem);overflow:hidden;padding:.15em}
.bonus-castle[data-active="true"] {outline:2px solid #ffed6d}
.bonus-castle-slot {position:absolute;border:1px solid currentColor;border-radius:50%;box-sizing:border-box}
.bonus-board[data-high-contrast="true"] .bonus-castle,.bonus-board[data-high-contrast="true"] .bonus-finish {
  background:#000!important;color:#fff!important;border-color:#fff}
.bonus-finish {position:absolute;box-sizing:border-box;color:#111;font-weight:bold;font-size:clamp(.45rem,1.2vw,.8rem)}
.bonus-finish span {position:absolute;transform:translate(-50%,-50%)}
.bonus-finish[data-preview="true"] {background:#ffed6d!important;color:#111!important}
.bonus-cell {position:absolute;box-sizing:border-box;border:1px solid #87929f;
  display:flex;align-items:center;justify-content:center;text-align:center;
  font-size:clamp(.42rem,1.4vw,.83rem);font-weight:700;color:#202a39;overflow:hidden}
.bonus-board[data-high-contrast="true"] .bonus-cell {color:#fff !important;background:#202020 !important;border-color:#fff}
.bonus-cell[data-preview="true"] {outline:2px solid #ffed6d;outline-offset:-2px;z-index:1;box-shadow:inset 0 0 0 2px #111}
.bonus-token {position:absolute;transform:translate(-50%,-50%);z-index:3;box-sizing:border-box;
  display:grid;place-items:center;border:0!important;background:transparent!important;padding:0!important;
  font-weight:bold;line-height:1;color:#fff;cursor:default;min-width:0;min-height:0}
.bonus-token:not(:disabled) {cursor:pointer;outline:2px solid #ffed6d;outline-offset:2px;border-radius:50%;z-index:4}
.bonus-token:not(:disabled):focus-visible {outline:3px solid white;outline-offset:3px}
.bonus-token-shape {width:100%;height:100%;display:grid;place-items:center;box-sizing:border-box;
  border:1px solid #182332;box-shadow:inset 0 0 0 1px #fffc;line-height:1;
  font-size:clamp(.45rem,1.35vw,.9rem);color:#111;text-shadow:0 0 2px #fff}
.bonus-token-shape[data-token-style]:not([data-token-style="default"]) {font-weight:900}
.bonus-board[data-high-contrast="true"] .bonus-token-shape {outline:2px solid white}
.bonus-board-player-list {display:flex;gap:.6em;flex-wrap:wrap;margin:.35em 0}
.bonus-board-player {display:flex;align-items:center;flex:1 1 13rem;min-width:0;flex-wrap:wrap;
  background:var(--card);border:2px solid currentColor;border-radius:10px;padding:12px;gap:12px}
.player-details {display:grid;min-width:0;flex:1 1 7em;gap:4px;overflow-wrap:anywhere}
.player-role {color:var(--muted)}
.turn-label,.player-pips {color:var(--gold)}
.turn-label::first-letter {text-transform:uppercase}
.player-progress {display:flex;flex-wrap:wrap;gap:8px}
.player-pips {letter-spacing:.1em}
.bonus-board-player[data-active="true"] {outline:2px solid var(--gold,#ffcd77);outline-offset:1px;font-weight:bold}
.bonus-board-player[data-active="true"][data-motion="true"] {animation:bonus-turn 2s ease-in-out infinite}
@keyframes bonus-turn {50% {box-shadow:0 0 9px var(--gold,#ffcd77)}}
.bonus-dice {display:flex;gap:.75em;flex-wrap:wrap;align-items:center}
.bonus-die {display:grid;grid-template-columns:repeat(3,1fr);grid-template-rows:repeat(3,1fr);
  background:#fffaf0;border:1px solid #857257;border-radius:.6em;box-shadow:0 3px 0 #8f806f;
  padding:.5em;gap:.2em;width:3.7em;height:3.7em;box-sizing:border-box}
.bonus-die[data-motion="true"] {animation:bonus-die-in .24s ease-out}
.bonus-die-dot {border-radius:50%;background:#20283a;aspect-ratio:1/1;width:100%;align-self:center}
.bonus-die-dot[data-visible="false"] {visibility:hidden}
@keyframes bonus-die-in {from {transform:rotate(-10deg) scale(.9)} to {transform:rotate(0) scale(1)}}
@media (prefers-reduced-motion:reduce){.bonus-die,.bonus-board-player{animation:none!important}}
`;
    doc.head.append(style);
}

function cellLabel(cell) {
    return [cell.pathId, 'square ' + cell.index, cell.type,
        cell.owner, cell.questionDifficulty].filter(Boolean).join(', ');
}
function cellColor(cell, mode) {
    switch (cell.type) {
        case 'SAFE': return '#b7e0bc';
        case 'SURPRISE': return '#d1b2f2';
        case 'QUESTION': return {EASY:'#75d98e',MEDIUM:'#ffe271',HARD:'#df5656'}[cell.questionDifficulty] || '#e1e1e1';
        case 'START': case 'ARROW': case 'HOME': return cell.owner ? playerColor(cell.owner,mode) : '#f8f3e7';
        default: return '#f8f3e7';
    }
}
function castle(stage,color,player,difficulty,mode,current) {
    const grid = gridSize(difficulty);
    const left = difficulty === 'EASY' ? ['RED','GREEN'].includes(color) : ['RED','BLUE'].includes(color);
    const top = difficulty === 'EASY' ? ['GREEN','YELLOW'].includes(color) : ['RED','GREEN'].includes(color);
    const node = element(stage,'div','bonus-castle');
    node.dataset.castleColor = color;
    node.dataset.active = String(current);
    Object.assign(node.style,{left:percent(.5+((left?-5:5)-2.35)/grid),
        top:percent(.5+((top?-5:5)-2.35)/grid),width:percent(4.7/grid),height:percent(4.7/grid),
        backgroundColor:playerColor(color,mode)});
    const name = player?.name ?? 'Not playing';
    const icon = avatar(player);
    node.setAttribute('role','img');
    node.setAttribute('aria-label',color+' castle, '+name+', avatar '+icon+(current?', current turn':''));
    element(node,'span',null,(current?'TURN: ':'')+color);
    element(node,'span',null,name+(icon==='default'?'':' · '+icon));
    for (let i=0;i<4;i++) {
        const slot = element(node,'span','bonus-castle-slot');
        Object.assign(slot.style,{left:percent(.5+((i%2===0?-.8:.8)-.36)/4.7),
            top:percent(.5+((i<2?-.8:.8)-.36)/4.7),width:percent(.72/4.7),height:percent(.72/4.7)});
    }
}
function finishRegions(stage,mode,cells,logicalCells) {
    const regions = [
        ['GREEN','polygon(0 0,100% 0,50% 50%)',50,15],
        ['YELLOW','polygon(100% 0,100% 100%,50% 50%)',85,50],
        ['BLUE','polygon(100% 100%,0 100%,50% 50%)',50,85],
        ['RED','polygon(0 100%,0 0,50% 50%)',15,50]
    ];
    for(const [color,clipPath,x,y] of regions) {
        const node = element(stage,'div','bonus-finish');
        node.dataset.finishColor = color;
        node.dataset.preview = 'false';
        Object.assign(node.style,{left:percent(.5-1.5/19),top:percent(.5-1.5/19),width:percent(3/19),
            height:percent(3/19),clipPath,backgroundColor:playerColor(color,mode)});
        node.setAttribute('role','img');
        node.setAttribute('aria-label',color+' finish region');
        const label = element(node,'span',null,color[0]);
        Object.assign(label.style,{left:x+'%',top:y+'%'});
        for(const cell of logicalCells)
            if(cell.owner===color) cells.set(positionKey(cell.pathId,cell.index),node);
    }
}
function shape(color) {
    return {RED:'circle(48%)',BLUE:'inset(3%)',GREEN:'polygon(50% 0,100% 100%,0 100%)',
        YELLOW:'polygon(50% 0,100% 50%,50% 100%,0 50%)'}[color] || 'circle(48%)';
}

export function renderBoard(container, snapshot, accessProfile = {}, onToken) {
    if (!snapshot || !Array.isArray(snapshot.cells) || !Array.isArray(snapshot.tokens))
        throw new TypeError('A game snapshot is required.');
    installStyle(container.ownerDocument);
    const prior = boards.get(container);
    const focus = container.ownerDocument.activeElement;
    const focusedToken = prior && container.contains(focus) ? focus?.dataset.tokenId : null;
    const profile = accessProfile ?? {};
    const mode = profile.colorMode ?? 'STANDARD';
    const motion = profile.reducedMotion !== true;
    const closed = snapshot.paused || snapshot.abandoned || snapshot.phase === 'GAME_FINISHED';
    const interactive = !closed && typeof onToken === 'function';
    const allowed = new Set(snapshot.allowedCommands ?? []);
    const legal = new Map();
    if (interactive && allowed.has('SELECT_TOKEN'))
        for (const move of snapshot.legalMoves ?? [])
            if (snapshot.tokens.some(t=>t.tokenId===move.tokenId && t.state!=='FINISHED')) legal.set(move.tokenId, move);
    const opponent = new Set(interactive && allowed.has('SELECT_OPPONENT_TOKEN')
        ? snapshot.pending?.eligibleTokenIds ?? [] : []);
    container.replaceChildren();
    const stage = element(container, 'div', 'bonus-board');
    stage.dataset.highContrast = String(profile.highContrast === true);
    stage.setAttribute('role','group');
    stage.setAttribute('aria-label',snapshot.difficulty + ' game board');
    const cells = new Map();
    const players = new Map((snapshot.players ?? []).map(p=>[p.color,p]));
    const actor = snapshot.pending?.actor ?? snapshot.activePlayer;
    for(const color of colors) castle(stage,color,players.get(color),snapshot.difficulty,mode,!closed && color===actor);
    const logicalFinish = [];
    let narrowest = .1;
    for (const cell of snapshot.cells) {
        if (!unit(cell.x) || !unit(cell.y) || !unit(cell.w) || !unit(cell.h) ||
                !cell.w || !cell.h || cell.x+cell.w>1.000001 || cell.y+cell.h>1.000001) continue;
        narrowest = Math.min(narrowest,cell.w,cell.h);
        if (snapshot.difficulty==='HARD' && cell.pathId.startsWith('HOME_') && cell.index===5) {
            logicalFinish.push(cell); continue;
        }
        const text = cell.type === 'QUESTION' ? '?' + (cell.questionDifficulty?.[0] ?? '') :
            (cell.type==='ARROW' ? arrow(cell.owner,snapshot.difficulty) :
                symbols[cell.type] ?? (cell.owner ? cell.owner[0] : cell.type==='START'?'S':''));
        const node = element(stage,'div','bonus-cell',text);
        Object.assign(node.style,{left:percent(cell.x),top:percent(cell.y),width:percent(cell.w),
            height:percent(cell.h),backgroundColor:cellColor(cell,mode)});
        node.dataset.pathId = cell.pathId;
        node.dataset.squareIndex = String(cell.index);
        node.setAttribute('role','img');
        node.setAttribute('aria-label',cellLabel(cell));
        node.title = cellLabel(cell);
        cells.set(positionKey(cell.pathId,cell.index),node);
    }
    if(snapshot.difficulty==='HARD') finishRegions(stage,mode,cells,logicalFinish);
    const tokens = new Map();
    const state = {cells, legal, tokens, stage};
    boards.set(container,state);
    for (const token of snapshot.tokens) {
        if (!unit(token.x) || !unit(token.y)) continue;
        const size = Math.max(.027, Math.min(.045,narrowest*.75));
        const button = element(stage,'button','bonus-token');
        button.type = 'button';
        button.dataset.tokenId = String(token.tokenId);
        const canSelect = typeof onToken === 'function' &&
            token.state !== 'FINISHED' && (legal.has(token.tokenId) || opponent.has(token.tokenId));
        button.disabled = !canSelect;
        button.tabIndex = canSelect ? 0 : -1;
        if(canSelect) button.dataset.focusKey = 'board-token-' + token.tokenId;
        const player = players.get(token.owner);
        const chosenStyle = tokenStyle(player);
        button.setAttribute('aria-label',token.owner + ' token ' + token.tokenId + ', ' + token.state
            + ', avatar ' + avatar(player) + ', token style ' + chosenStyle + (canSelect ? ', selectable' : ''));
        Object.assign(button.style,{left:percent(token.x),top:percent(token.y),
            width:percent(size),height:percent(size)});
        const marker = element(button,'span','bonus-token-shape',styleMarks[chosenStyle] ?? marks[token.owner] ?? '?');
        marker.dataset.tokenStyle = chosenStyle;
        marker.setAttribute('aria-hidden','true');
        marker.dataset.playerColor = token.owner;
        marker.dataset.accessToken = '';
        marker.style.backgroundColor = playerColor(token.owner,mode);
        marker.style.clipPath = mode === 'STANDARD' ? 'circle(48%)' : shape(token.owner);
        // Inline colors and owner shapes remain authoritative even with the accessibility stylesheet.
        marker.style.color = ['MONOCHROME','PROTAN','DEUTAN','TRITAN'].includes(mode) && token.owner==='RED' ? '#fff' : '#111';
        if (canSelect) {
            const active = () => boards.get(container) === state && !button.disabled && container.contains(button);
            button.addEventListener('click', () => { if (active()) onToken(token.tokenId); });
            const preview = () => { if (active()) showMovePreview(container,legal.get(token.tokenId) ?? null); };
            button.addEventListener('pointerenter',preview);
            button.addEventListener('focus',preview);
            button.addEventListener('pointerleave',()=>{if(active())showMovePreview(container,null);});
            button.addEventListener('blur',()=>{if(active())showMovePreview(container,null);});
        }
        tokens.set(String(token.tokenId),button);
    }
    const list = element(container,'div','bonus-board-player-list');
    for (const player of snapshot.players ?? []) {
        const current = !closed && player.color === (snapshot.pending?.actor ?? snapshot.activePlayer);
        const label = element(list,'div','bonus-board-player');
        label.append(avatarImage(container.ownerDocument, player.avatarId));
        const details = element(label,'div','player-details');
        element(details,'strong','player-name',player.name);
        const role = player.kind === 'BOT' ? ' · Bot' : player.kind === 'HUMAN' ? ' · Human' : '';
        element(details,'span','player-role',(marks[player.color] ?? '') + ' ' + player.color + role);
        if (current) element(details,'strong','turn-label','current turn');
        const count = player.finishedTokens;
        const known = Number.isInteger(count) && count >= 0 && count <= 4;
        const progress = element(details,'span','player-progress');
        if (known) element(progress,'span','player-pips','●'.repeat(count)+'○'.repeat(4-count))
            .setAttribute('aria-hidden','true');
        element(progress,'span',null,known ? count+'/4 finished' : 'Finished count unavailable');
        label.dataset.active = String(current);
        label.dataset.motion = String(motion);
        label.style.borderColor = profile.highContrast ? '#fff' : current ? 'var(--gold)' : playerColor(player.color,mode);
        if (current) label.setAttribute('aria-current','true');
    }
    if (focusedToken != null && tokens.has(focusedToken) && !tokens.get(focusedToken).disabled)
        tokens.get(focusedToken).focus();
}

/** Only display the path transmitted by the current authoritative snapshot. */
export function showMovePreview(container, move) {
    const state = boards.get(container);
    if (!state) return;
    for (const node of state.cells.values()) node.dataset.preview = 'false';
    if (!move) return;
    const authorized = state.legal.get(move.tokenId);
    if (!authorized) return;
    for (const pos of authorized.path ?? []) {
        const cell = state.cells.get(positionKey(pos.pathId,pos.squareIndex));
        if (cell) cell.dataset.preview = 'true';
    }
    if (authorized.destination) {
        const cell = state.cells.get(positionKey(authorized.destination.pathId,authorized.destination.squareIndex));
        if (cell) cell.dataset.preview = 'true';
    }
}
const pips = {1:[4],2:[0,8],3:[0,4,8],4:[0,2,6,8],5:[0,2,4,6,8],6:[0,2,3,5,6,8]};
function die(parent, value, title, motion) {
    if (!Object.hasOwn(pips,value)) return;
    const block = element(parent,'div','bonus-die-block');
    const face = element(block,'div','bonus-die');
    face.dataset.motion = String(motion);
    face.setAttribute('role','img');
    face.setAttribute('aria-label',title + ': ' + value);
    for (let i=0;i<9;i++) {
        const dot = element(face,'span','bonus-die-dot');
        dot.dataset.visible = String(pips[value].includes(i));
        dot.setAttribute('aria-hidden','true');
    }
    element(block,'span','bonus-die-caption',title + ': ' + value);
}

// A stable event identity distinguishes a new equal-valued roll from a refresh.
export function renderDice(container, roll, reducedMotion = false, identity = null) {
    installStyle(container.ownerDocument);
    container.replaceChildren();
    if (!roll) { diceEvents.delete(container); element(container,'p',null,'Roll the dice to begin.'); return; }
    const key = identity?.eventId == null ? null : JSON.stringify([identity.gameId ?? null,identity.eventId]);
    const motion = !reducedMotion && identity?.settled !== true && (key===null || diceEvents.get(container)!==key);
    if(key!==null) diceEvents.set(container,key); else diceEvents.delete(container);
    const row = element(container,'div','bonus-dice');
    die(row,roll.regular,'Regular die',motion);
    if (roll.multiplier != null) {
        const title = roll.kind === 'SPECIAL' || identity?.diceDifficulty === 'HARD' ? 'UltraBoost'
            : identity?.diceDifficulty === 'MEDIUM' ? 'Boost' : 'Multiplier';
        die(row,roll.multiplier,title,motion);
    }
    element(container,'p',null,'Common steps: ' + roll.commonSteps + ' · Home steps: ' + roll.homeSteps);
}
