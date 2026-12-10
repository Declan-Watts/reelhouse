import { describe, expect, test } from 'bun:test';
import { clientIp } from '../src/app.ts';

const req = (ip?: string) => new Request('http://relay/v1/downloads', { headers: ip ? { 'cf-connecting-ip': ip } : {} });

describe('clientIp', () => {
  test('trusts CF-Connecting-IP only from the local tunnel', () => {
    expect(clientIp(req('203.0.113.9'), '127.0.0.1')).toBe('203.0.113.9');
    expect(clientIp(req('203.0.113.9'), '::1')).toBe('203.0.113.9');
  });
  test('ignores the header from any other peer', () => {
    expect(clientIp(req('203.0.113.9'), '10.0.0.30')).toBe('10.0.0.30');
    expect(clientIp(req(), '127.0.0.1')).toBe('127.0.0.1');
    expect(clientIp(req(), undefined)).toBe('unknown');
  });
});
