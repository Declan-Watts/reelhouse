import { describe, expect, it } from 'vitest';
import { parseServerResources, type PlexConnectionDto } from '../data/plexModels';
import { sortConnections } from '../data/serverDiscovery';

describe('ServerDiscoveryTest', () => {
  it('filters only server resources and preserves access tokens', () => {
    const fixture = JSON.stringify([
      {
        name: 'Living Room TV',
        product: 'Plex for Android (TV)',
        provides: 'client,player',
        clientIdentifier: 'client-1',
        accessToken: 'fake-client-token',
        owned: true,
        connections: [
          {
            protocol: 'http',
            address: '10.0.0.25',
            port: 32500,
            uri: 'http://10.0.0.25:32500',
            local: true,
            relay: false,
          },
        ],
      },
      {
        name: 'Home NAS',
        product: 'Plex Media Server',
        provides: 'server',
        clientIdentifier: 'server-1',
        accessToken: 'fake-server-token-1',
        owned: true,
        connections: [
          {
            protocol: 'https',
            address: '10.0.0.50',
            port: 32400,
            uri: 'https://192-168-1-50.example.plex.direct:32400',
            local: true,
            relay: false,
            IPv6: false,
          },
        ],
      },
      {
        name: 'Friend Box',
        product: 'Plex Media Server',
        provides: 'server,controller',
        clientIdentifier: 'server-2',
        accessToken: 'fake-server-token-2',
        owned: false,
        connections: [
          {
            protocol: 'https',
            address: '203.0.113.10',
            port: 32400,
            uri: 'https://203-0-113-10.example.plex.direct:32400',
            local: false,
            relay: false,
          },
        ],
      },
      {
        name: 'Offline Server',
        product: 'Plex Media Server',
        provides: 'server',
        clientIdentifier: 'server-3',
        accessToken: 'fake-server-token-3',
        owned: true,
        connections: [],
      },
    ]);

    const servers = parseServerResources(fixture);
    expect(servers).toHaveLength(2);
    expect(servers[0]?.id).toBe('server-1');
    expect(servers[0]?.name).toBe('Home NAS');
    expect(servers[0]?.accessToken).toBe('fake-server-token-1');
    expect(servers[0]?.owned).toBe(true);
    expect(servers[1]?.id).toBe('server-2');
    expect(servers[1]?.name).toBe('Friend Box');
    expect(servers[1]?.accessToken).toBe('fake-server-token-2');
    expect(servers[1]?.owned).toBe(false);
  });

  it('orders connections local -> remote -> relay, HTTPS over HTTP, IPv4 over IPv6', () => {
    const conn = (partial: Partial<PlexConnectionDto> & { uri: string }): PlexConnectionDto => ({
      protocol: 'https',
      address: '',
      port: 32400,
      local: false,
      relay: false,
      ipv6: false,
      ...partial,
    });

    const connections = [
      conn({ protocol: 'https', uri: 'https://relay.plex.direct:443', local: false, relay: true }),
      conn({ protocol: 'http', uri: 'http://203.0.113.10:32400', local: false, relay: false }),
      conn({ protocol: 'http', uri: 'http://10.0.0.50:32400', local: true, relay: false }),
      conn({ protocol: 'https', uri: 'https://203-0-113-10.plex.direct:32400', local: false, relay: false }),
      conn({ protocol: 'https', uri: 'https://192-168-1-50.plex.direct:32400', local: true, relay: false, ipv6: false }),
      conn({ protocol: 'https', uri: 'https://local-v6.plex.direct:32400', local: true, relay: false, ipv6: true }),
      conn({ protocol: 'https', uri: 'https://weird-local-relay.plex.direct:443', local: true, relay: true }),
    ];

    expect(sortConnections(connections).map((c) => c.uri)).toEqual([
      'https://192-168-1-50.plex.direct:32400',
      'https://local-v6.plex.direct:32400',
      'http://10.0.0.50:32400',
      'https://203-0-113-10.plex.direct:32400',
      'http://203.0.113.10:32400',
      'https://relay.plex.direct:443',
      'https://weird-local-relay.plex.direct:443',
    ]);
  });
});
