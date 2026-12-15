#!/usr/bin/env python3
"""Local, per-pair provisioning. Requires temporary LOCAL_PROVISIONING=1 builds.
No cloud account or credentials are read. Never prints the generated shared key.
"""
import argparse
import json
import secrets
import subprocess

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--adb', default='adb')
p.add_argument('--phone', required=True, help='authorized phone ADB serial')
p.add_argument('--watch', required=True, help='authorized watch ADB serial')
p.add_argument('--watch-name', default='OPPO Watch X3', help='unique bonded device name prefix')
a = p.parse_args()
pkg = 'dev.ohealth.watchlocal'

def call(serial, *args, data=None):
    r = subprocess.run([a.adb, '-s', serial, *args], input=data, capture_output=True, timeout=30)
    if r.returncode:
        raise RuntimeError('ADB operation failed; check authorization and temporary provisioning build')
    return r.stdout

watch_devices = json.loads(call(a.watch, 'exec-out', 'run-as', pkg, 'cat', 'files/bonded.json'))
phone_devices = json.loads(call(a.phone, 'exec-out', 'run-as', pkg, 'cat', 'files/bonded.json'))
phones = [d for d in watch_devices if d.get('type') in (1, 3)]
watches = [d for d in phone_devices if d.get('type') in (1, 3) and d.get('name', '').startswith(a.watch_name)]
if len(phones) != 1 or len(watches) != 1:
    raise RuntimeError('Bonded peer is ambiguous; do not guess or copy another device configuration')
key = secrets.token_hex(32)
for serial, role, peer in [(a.watch, 'watch', phones[0]['address']), (a.phone, 'phone', watches[0]['address'])]:
    config = json.dumps(dict(role=role, peer=peer, key=key)).encode()
    call(serial, 'shell', 'run-as', pkg, 'mkdir', '-p', 'files')
    call(serial, 'shell', '-T', 'run-as', pkg, 'tee', 'files/pair.json', data=config)
    if call(serial, 'exec-out', 'run-as', pkg, 'cat', 'files/pair.json') != config:
        raise RuntimeError('Private pairing verification failed; do not enable relay')
print('Both private configurations verified. Overwrite both devices with the non-debug build now.')
