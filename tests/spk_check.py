"""Reads an .spk the way the camera's installer does and checks it holds the original APK.

Usage: spk_check.py ORIGINAL.apk PACKAGE.spk
The RSA public key is the one in the camera's installer (published by Sony-PMCA-RE, MIT licence).
AES blocks are decrypted with the openssl command, so no Python packages are needed.
"""
import struct, subprocess, sys

RSA_N = 18546786124031929736450043032989194943881708896956310049376885815353452452737129160084493534424259917885859685404970368509019605185259963806563452189947051455437552314477916953143062044204000233355686480383169448909078186398717520581109145341225470292554937903142958836844346971293647348222873983594916965142879437008833178868483114882377493704135238091195859303789511256231440821207663503100500629361938642335839866157113610679689132138679971646420026197437282015245989139338190682985702090970027710310551550127193083201786677858304822056545507776969720889751356415799936270667430411556285015304886252479659945984429
RSA_E = 65537
BLOCK = 0x100000 + 16  # 1 MiB of APK, padded

def main(apk_path, spk_path):
    apk = open(apk_path, 'rb').read()
    spk = open(spk_path, 'rb').read()
    assert spk[:4] == b'1spk', 'wrong magic'
    key_off, = struct.unpack('<i', spk[4:8])
    pos = 8 + key_off
    key_size, = struct.unpack('<i', spk[pos:pos + 4])
    wrapped = spk[pos + 4:pos + 4 + key_size]
    data = spk[pos + 4 + key_size:]
    key = pow(int.from_bytes(wrapped, 'big'), RSA_E, RSA_N).to_bytes(key_size, 'big')[-16:]
    out = b''
    for i in range(0, len(data), BLOCK):
        out += subprocess.run(['openssl', 'enc', '-d', '-aes-128-ecb', '-K', key.hex()],
                              input=data[i:i + BLOCK], capture_output=True, check=True).stdout
    assert out == apk, 'decrypted %d bytes, expected %d' % (len(out), len(apk))
    print('spk ok: %d bytes of APK in %d blocks' % (len(apk), (len(data) + BLOCK - 1) // BLOCK))

if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
