# High Availability Testing Guide

This document describes how to validate the HA (High Availability) cluster failover functionality, both with two physical phones and with simulated/mock environments.

## Architecture Overview

The HA system consists of:
- **Leader election**: Lowest member ID becomes leader
- **App placement**: HA apps are promoted on the leader; **single-active** (opt-in, 1.0.14) also stops a follower's copy
- **Failover**: When leader goes offline, next member becomes leader and starts HA apps
- **Restore**: Apps stopped by single-active start again when the node becomes leader, the option is turned off, or the cluster goes away
- **State persistence**: Cluster state survives restarts via `cluster/state.json`; stopped apps are tracked in `ha_stopped`

## Testing with Two Physical Phones (Recommended)

### Prerequisites
- Two Android phones with Phone Server 1.0.14+
- Both on same Wi-Fi or connected via Tailscale
- Cluster pairing completed (see Cluster setup guide)

### Test Procedure

1. **Verify initial state**
   - Open Cluster page on both phones
   - Confirm both show "Online" status
   - Note which phone is leader (shows crown icon)

2. **Deploy HA app**
   - Install an HA-capable app (e.g., Syncthing) on both phones
   - Enable HA for that app on the leader
   - Verify app starts only on leader

3. **Simulate leader failure**
   - On leader phone: Force-stop Phone Server app
   - Or: Disable Wi-Fi on leader phone
   - Or: Reboot leader phone

4. **Verify failover**
   - On follower phone: Cluster page should show leader as offline
   - Follower should become new leader (crown icon moves)
   - HA app should start on new leader within 30 seconds

5. **Verify recovery**
   - Restart Phone Server on original leader
   - Original leader should rejoin as follower
   - HA app should remain on current leader (no flapping)

6. **Single-active mode (optional)**
   - Turn on **Cluster → High availability → Only one active copy**
   - Confirm the follower stops its copy within one HA sweep and the leader keeps serving it
   - Stop the leader: the new leader starts the app (a short outage is expected), and the old
     leader's copy stays stopped while it is offline
   - Turn the option off: the follower starts its copy again
   - Take the second phone out of the cluster: the remaining phone restarts the apps it had
     stopped, so nothing stays stopped for good

## Testing with Mock/Simulated Environment (Single Phone)

When a second physical phone is not available, use the built-in mock server:

### Dashboard Mock Tests
```bash
node --test tests/dashboard-mock.test.cjs
```

The mock server simulates:
- Two cluster members with different IPs
- Leader election and failover
- HA app start/stop on failover
- Network discovery results

### Key Mock Test: `mock covers power profiles, app use, Shizuku grants and backup progress`
This test validates:
- Cluster state with multiple members
- Leader election logic
- HA app placement
- Failover simulation

### Manual Mock Test Procedure
1. Start mock server:
   ```bash
   node tests/dashboard-mock/server.cjs
   ```
2. Open dashboard at `http://localhost:8787`
3. Login with password `demo`
4. Navigate to Cluster page
5. Observe two members: `mock-phone` (self) and `new-phone`
6. Use browser dev tools to simulate member going offline
7. Verify leader election and HA app failover

## Automated Validation

### Unit Tests (JVM)
```bash
./gradlew testFullDebugUnitTest --tests 'dev.phoneserver.ClusterTest' --tests 'dev.phoneserver.HaCoreTest'
```
Key tests:
- `approvedRequestBecomesAMemberAndSurvivesARestart`
- `peerAddressesCannotCarryPathsOrHeaders`
- `aPeerRemembersEverySafeAddressItMovedBetween`
- `onlyTheLeaderStartsAndFollowersStopOnlyInSingleActiveMode`
- `aFollowerStartsAgainWhatItStoppedWhenSingleActiveGoesAway`

### Node.js Tests
```bash
node --test tests/dashboard-mock.test.cjs tests/dashboard-redesign.test.cjs
```
Key tests:
- Cluster member rendering
- Failover simulation
- HA app placement validation

## Validation Checklist

| Test | Physical Phones | Mock Only | Status |
|------|----------------|-----------|--------|
| Initial pairing | ✅ | ✅ | ✅ |
| Leader election | ✅ | ✅ | ✅ |
| HA app on leader only | ✅ | ✅ | ✅ |
| Failover on leader loss | ✅ | ✅ | ⏳ |
| App auto-start on failover | ✅ | ⏳ | ⏳ |
| Original leader rejoins as follower | ✅ | ⏳ | ⏳ |
| No flapping on recovery | ✅ | ⏳ | ⏳ |
| Single-active stops followers | ✅ | ✅ | ⏳ |
| Single-active restores on promotion / opt-out / leave | ✅ | ✅ | ⏳ |
| Multi-network (Wi-Fi + Tailscale) | ✅ | N/A | ⏳ |
| Network change recovery | ✅ | N/A | ⏳ |

## Known Limitations

1. **Single-phone testing**: Cannot fully validate network partition scenarios
2. **Mock limitations**: Mock uses in-memory state, doesn't persist across restarts
3. **Tailscale dependency**: Multi-network recovery requires Tailscale on both phones
4. **Timing**: Failover detection takes 10-30 seconds (configurable via heartbeat interval)

## Debugging Tips

1. **Cluster logs**: Check `logcat -s Cluster` on Android
2. **Dashboard Network tab**: Monitor `/api/cluster` polling
3. **Mock server logs**: Enable debug logging in `dashboard-mock/server.cjs`
4. **Cluster state file**: Inspect `filesDir/cluster/state.json`

## Future Improvements

- [ ] Automated failover timing tests
- [ ] Network partition simulation
- [ ] Multi-datacenter simulation
- [ ] Chaos engineering integration (Litmus/Gremlin)
- [ ] Automated physical phone testing via ADB/USB