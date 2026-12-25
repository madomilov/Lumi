// The line to Lumi. The sandbox can't call out, so Lumi asks for what happened (`wait`) and answers what was asked.

let nextId = 1;
const asked = new Map();
let events = [];
let waiter = null;

export function tell(event) {
  events.push(event);
  if (!waiter) return;
  const go = waiter;
  waiter = null;
  // A moment later, so that everything that happens at once goes over in one go.
  Promise.resolve().then(() => Promise.resolve()).then(() => go(take()));
}

function take() {
  const all = JSON.stringify(events);
  events = [];
  return all;
}

/** Asks Lumi for something and waits for the answer. */
export function ask(kind, what) {
  const id = nextId++;
  return new Promise((resolve, reject) => {
    asked.set(id, { resolve, reject });
    tell({ kind, id, ...what });
  });
}

export function wait() {
  return events.length ? take() : new Promise(resolve => (waiter = resolve));
}

export function answer(id, value) {
  const one = asked.get(id);
  asked.delete(id);
  one?.resolve(value);
}

export function refuse(id, why) {
  const one = asked.get(id);
  asked.delete(id);
  one?.reject(new TypeError(why));
}

// Timers

const timers = new Map();

function start(run, ms, again, args) {
  const id = nextId++;
  timers.set(id, { run, ms, again, args });
  tell({ kind: 'timer', id, ms: Math.max(0, Number(ms) || 0) });
  return id;
}

export const setTimeout = (run, ms, ...args) => start(run, ms, false, args);
export const setInterval = (run, ms, ...args) => start(run, Math.max(10, Number(ms) || 0), true, args);
export const clearTimer = id => void timers.delete(id);

export function tick(id) {
  const timer = timers.get(id);
  if (!timer) return;
  if (timer.again) tell({ kind: 'timer', id, ms: timer.ms });
  else timers.delete(id);
  timer.run(...timer.args);
}
