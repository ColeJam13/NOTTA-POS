import { formatTimeAgo, formatUpcharge, formatTimeLeft } from './formatters';

// formatTimeAgo compares a stamp with "now", and a real "now" moves while a test runs.
// Here it stands still: every test runs at 2:30 in the afternoon on Wednesday 18 November
// 2026, so "five minutes ago" is five minutes exactly, on a fast machine or a slow one.
// (toFake: ['Date'] replaces only the clock, not timers.)
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(new Date(2026, 10, 18, 14, 30, 0));
});

afterEach(() => {
  vi.useRealTimers();
});

test('formatUpcharge shows upcharges with a plus, discounts with a minus, and nothing for free modifiers', () => {
  expect(formatUpcharge(2)).toBe('+$2.00');
  expect(formatUpcharge(0.5)).toBe('+$0.50');
  expect(formatUpcharge(-1)).toBe('-$1.00');
  expect(formatUpcharge(0)).toBe('');
  expect(formatUpcharge(null)).toBe('');
  expect(formatUpcharge(undefined)).toBe('');
});

test('formatTimeAgo counts minutes, then hours and minutes, then days', () => {
  const minutesAgo = (minutes) => new Date(Date.now() - minutes * 60 * 1000).toISOString();

  expect(formatTimeAgo(minutesAgo(5))).toBe('5m ago');
  expect(formatTimeAgo(minutesAgo(135))).toBe('2h 15m ago');
  expect(formatTimeAgo(minutesAgo(3 * 24 * 60))).toBe('3d ago');
});

test('formatTimeAgo counts whole units and never rounds up', () => {
  // Possible to check to the second only because the clock stands still
  const secondsAgo = (seconds) => new Date(Date.now() - seconds * 1000).toISOString();

  expect(formatTimeAgo(secondsAgo(59))).toBe('0m ago');
  expect(formatTimeAgo(secondsAgo(60))).toBe('1m ago');
  expect(formatTimeAgo(secondsAgo(5 * 60 + 59))).toBe('5m ago');

  expect(formatTimeAgo(secondsAgo(60 * 60 - 1))).toBe('59m ago');
  expect(formatTimeAgo(secondsAgo(60 * 60))).toBe('1h 0m ago');

  expect(formatTimeAgo(secondsAgo(24 * 60 * 60 - 1))).toBe('23h 59m ago');
  expect(formatTimeAgo(secondsAgo(24 * 60 * 60))).toBe('1d ago');
});

test('formatTimeAgo never shows a negative time when this device is a little behind the server', () => {
  // The server stamped the order 20 seconds "in the future" by this device's clock
  const slightlyAhead = new Date(Date.now() + 20 * 1000).toISOString();
  expect(formatTimeAgo(slightlyAhead)).toBe('0m ago');
});

test('formatTimeLeft says seconds under a minute, then minutes rounded up', () => {
  expect(formatTimeLeft(1)).toBe('1 second');
  expect(formatTimeLeft(45)).toBe('45 seconds');
  expect(formatTimeLeft(60)).toBe('1 minute');
  expect(formatTimeLeft(61)).toBe('2 minutes');           // Rounded up: never told a wait shorter than it is
  expect(formatTimeLeft(272)).toBe('5 minutes');
  expect(formatTimeLeft(300)).toBe('5 minutes');
});
