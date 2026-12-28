# StoryTags blob format

Generate a fresh AES-256-GCM key for each draft. Pass a Blob, the key and `blobAad(tagId, kind)` to `encryptBlob`. Use the canonical tag ID returned by the API and one of `meta`, `audio` or `photo`. The receiver reconstructs the same UTF-8 `tagId:kind` from the intended location. Changing either field invalidates authentication.

| Offset | Bytes | Contents |
|---|---:|---|
| 0 | 12 | New random IV for every encryption |
| 12 | Plaintext length | Ciphertext |
| End minus 16 | 16 | GCM authentication tag |

The format has 28 bytes of overhead. There is no embedded version, kind or MIME header. This replaces the draft’s version byte, slot-derived IV and pipe-separated AAD. Encrypted uploads use `application/octet-stream`. Enforce upload limits including overhead and reject empty story content in the publication flow. Retry an upload with its original encrypted bytes. Create a new key for a replacement draft.

Use `exportKeyToFragment` only to construct the local hash. It returns `#k=` followed by 43 unpadded base64url characters. Pass only `location.hash` to `importKeyFromFragment`. Generated keys support encryption, decryption and export. Imported viewing keys are non-extractable and decrypt-only. Anyone holding the fragment can still recover the raw key. Never send it in a request or include it in logs.

`decryptBlob` returns bytes with no media type after authentication. Restore the type from authenticated metadata before playback. Both operations buffer a whole blob in memory. Validate incoming sizes before reading bodies. Never retry authentication with different AAD or parse failed output.

References — [WebCrypto AES-GCM](https://www.w3.org/TR/webcrypto/#aes-gcm), [RFC 4648 §§3.5 and 5](https://www.rfc-editor.org/rfc/rfc4648#section-5).
