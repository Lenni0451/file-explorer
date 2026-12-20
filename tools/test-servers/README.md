# Test servers

Servers for trying the network file systems, from a phone in the same network and from the live tests.
All of them share the folder `./data` (git-ignored) and use the login **test / test**.

```sh
sudo docker compose -f tools/test-servers/docker-compose.yml up -d
sudo docker compose -f tools/test-servers/docker-compose.yml down
```

| Service | Address | Notes |
| --- | --- | --- |
| Samba | `smb://<PC>/share` (port 445) | `./data` is the share `share` |
| FTP / FTPS | `ftp://<PC>` (port 21, passive 30100–30109) | explicit FTPS with a self-signed certificate |
| SFTP | `sftp://<PC>:2222` | `./data` is the folder `share` in the home directory |
| WebDAV | `http://<PC>:8090/dav` | rclone, Basic authentication |

`PUBLICHOST` in the compose file must be the PC's address in the local network; the FTP server tells clients to
connect there for passive transfers. The passive ports are 30100–30109 because 30000+ are often taken.

pure-ftpd takes about 4 seconds for every login (and 8 for a wrong password): it checks passwords with a
deliberately slow hash. That is the server, not the app.

## Live tests

Skipped unless their variable is set:

```sh
FE_SMB_HOST=127.0.0.1 ./gradlew :vfs:smb:test
FE_FTP_HOST=127.0.0.1 ./gradlew :vfs:ftp:test
FE_WEBDAV_URL=http://127.0.0.1:8090/dav ./gradlew :vfs:webdav:test
```

`FE_SMB_PORT` sets the port of a Samba server that doesn't listen on 445.

The FTP live test compares what it reads with `data/big.bin`, which has to exist (any file of at least 150 MB
named like that).
