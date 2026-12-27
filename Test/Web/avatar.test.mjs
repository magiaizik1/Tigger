import test from 'node:test';
import assert from 'node:assert/strict';
import {avatarIds, avatarImage} from '../../src/Web/static/avatar.js';

function make(id, alt) {
    const requests = [];
    const doc = {createElement(tag) {
        assert.equal(tag,'img');
        return {
            setAttribute(name,value) { this[name] = value; },
            addEventListener(name,fn) { this[name] = fn; },
            set src(value) { requests.push(value); },
            set innerHTML(_) { assert.fail('Avatar data must never be interpreted as HTML'); }
        };
    }};
    return {img:avatarImage(doc,id,56,alt), requests};
}

test('eight packaged images have stable local paths and decorative labels',()=>{
    assert.deepEqual(avatarIds,['default','tiger','fox','owl','panda','rabbit','koala','cat']);
    for (const id of avatarIds) {
        const {img,requests}=make(id);
        assert.deepEqual(requests,['/avatars/'+id+'.png']);
        assert.equal(img.width,56);
        assert.equal(img.height,56);
        assert.equal(img.alt,'');
        assert.equal(img['aria-hidden'],'true');
    }
});
test('unsafe values use the default without coercion or a retry loop',()=>{
    for (const id of [null,undefined,'../secret','__proto__','https://example.org/x','<img>',{}]) {
        const {img,requests}=make(id);
        img.error();
        assert.deepEqual(requests,['/avatars/default.png']);
        assert.equal(img.hidden,true);
    }
});
test('a missing image falls back once and keeps standalone text available',()=>{
    const {img,requests}=make('owl','Owl avatar');
    img.error(); img.error();
    assert.deepEqual(requests,['/avatars/owl.png','/avatars/default.png']);
    assert.equal(img.alt,'Owl avatar');
    assert.equal(img.hidden,false);
    assert.equal(img['aria-hidden'],undefined);
});
