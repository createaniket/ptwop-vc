import {
  formatDuration,
  initials,
  isValidIPv4,
  isValidRoomId,
  normalizeRoomId,
  parsePort,
} from '../src/utils/format';

describe('connection input validation', () => {
  it('accepts IPv4 addresses and rejects anything else', () => {
    expect(isValidIPv4('192.168.1.20')).toBe(true);
    expect(isValidIPv4(' 10.0.0.5 ')).toBe(true);
    expect(isValidIPv4('192.168.1')).toBe(false);
    expect(isValidIPv4('192.168.1.256')).toBe(false);
    expect(isValidIPv4('host.local')).toBe(false);
  });

  it('normalises and validates room IDs', () => {
    expect(normalizeRoomId(' k7p-2qx ')).toBe('K7P2QX');
    expect(isValidRoomId('K7P2QX')).toBe(true);
    expect(isValidRoomId('ABC')).toBe(false);
    expect(isValidRoomId('ABCDEFGHIJKLM')).toBe(false);
  });

  it('parses ports with a default', () => {
    expect(parsePort('')).toBe(8765);
    expect(parsePort('9000')).toBe(9000);
    expect(parsePort('0')).toBeNull();
    expect(parsePort('70000')).toBeNull();
    expect(parsePort('80a')).toBeNull();
  });
});

describe('formatting', () => {
  it('formats call durations', () => {
    expect(formatDuration(0)).toBe('0:00');
    expect(formatDuration(65_000)).toBe('1:05');
    expect(formatDuration(3_725_000)).toBe('1:02:05');
  });

  it('builds avatar initials', () => {
    expect(initials('Pixel 7')).toBe('P7');
    expect(initials('Galaxy')).toBe('GA');
    expect(initials('')).toBe('?');
  });
});
