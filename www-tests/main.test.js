// Run: node --test www-tests/main.test.js
// Leaving a game: the app is always told, stars and daily tasks need real playing time.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SRC = fs.readFileSync(
  path.join(__dirname, '..', 'app', 'src', 'androidMain', 'assets', 'www', 'main.js'), 'utf8');

function closeAfter(ms) {
  const calls = [];
  const log = name => (...args) => calls.push([name, ...args].join(' '));
  const window = {
    addEventListener() {},
    AndroidBridge: {showBanner: log('showBanner'), gameClosed: log('gameClosed')},
    AndroidChallenge: {onGameClosed: log('task')},
  };
  const ctx = vm.createContext({window, document: {getElementById: () => null}, Date: {now: () => ms}});
  vm.runInContext(SRC, ctx);
  const GameManager = vm.runInContext('GameManager', ctx);
  GameManager.prototype.closeGame.call({
    games: [{id: 'maze', pts: 30}], currentGameId: 'maze', gameOpenedAt: 0,
    showRewardScreen: log('reward'), addPoints: log('points'),
  });
  return calls;
}

test('opening a game and leaving at once earns nothing', () => {
  assert.deepStrictEqual(closeAfter(14999), ['showBanner', 'gameClosed']);
});

test('playing for 15 seconds earns the stars and counts for the daily task', () => {
  assert.deepStrictEqual(closeAfter(15000), ['showBanner', 'gameClosed', 'reward 30', 'points 30', 'task maze']);
});
