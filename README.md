<h1 align="center">
  <img src="src/main/resources/icon.png" alt="Komm icon" width="80"><br>
  Komm Server
</h1>

<h3 align="center">
  Host your own <a href="https://kommvoice.com">Komm</a> community.
</h3>

<p align="center">
  Voice and video rooms, screen sharing, chat and soundboards, on your own machine.<br>
  The database and the media server are built in.
</p>

<p align="center">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-orange?logo=openjdk&logoColor=white">
  <img alt="Spring Boot 4" src="https://img.shields.io/badge/Spring%20Boot-4-6DB33F?logo=springboot&logoColor=white">
  <img alt="Embedded PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-embedded-4169E1?logo=postgresql&logoColor=white">
  <img alt="Embedded LiveKit" src="https://img.shields.io/badge/LiveKit-embedded-FF6352">
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/License-MIT-blue"></a>
</p>

---

## Why your own server

- **It is yours.** Messages, files and voice stay on your machine. The central hub only handles accounts, and never sees them.
- **Nothing to configure.** No database to set up, no domain name, no certificate to buy.
- **Encrypted.** The server uses HTTPS from its first start, and calls are end-to-end encrypted.
- **Easy to update.** One command, and the previous version comes back if the new one does not start.

## Set it up

**1. Create the server in the [Komm app](https://github.com/B077AS/komm).** Create an installation, give it a name and choose the ports. Then click
**Get Verification Code**. The code works once.

**2. Install it.** Choose one:

**Windows:** install [Java 25](https://adoptium.net) with "Set JAVA_HOME" ticked, then run `Komm-Server-Setup.exe` from the
[latest release](https://github.com/B077AS/komm-server/releases/latest) and paste the code.

**Linux:**

```bash
sudo apt install openjdk-25-jre-headless
curl -LO https://github.com/B077AS/komm-server/releases/latest/download/komm-server-linux-x64.tar.gz
tar xzf komm-server-linux-x64.tar.gz && cd komm-server-linux-x64
sudo ./install.sh --code <your code>
```

**Docker,** on Linux:

```bash
curl -LO https://raw.githubusercontent.com/B077AS/komm-server/main/docker/docker-compose.yml
KOMM_SETUP_TOKEN=<your code> docker compose up -d
```

**3. Open the ports** on your router and firewall, if friends connect over the internet. Use your own numbers if you changed them in the app:

| Port | What |
|---|---|
| **8090** TCP | The server |
| **7881** TCP | Voice, when UDP does not work |
| **7882** UDP | Voice |

The server is online in the app within seconds. Share an invite link, and you are done.

## Use it

| | Windows and Linux | Docker |
|---|---|---|
| Status | `kommserver status` | `docker compose ps` |
| Logs | `kommserver logs -f` | `docker compose logs -f` |
| Start, stop, restart | `kommserver start`, `stop`, `restart` | `docker compose start`, `stop`, `restart` |
| **Update** | `kommserver update` | `docker compose pull && docker compose up -d` |
| **Your data** | `data/` in the install folder | the volume `komm-data` |

Use `sudo` on Linux, and a Command Prompt opened as administrator on Windows. The install folder is `/opt/komm-server` or
`C:\ProgramData\Komm\Server`.

- **Back up your data.** `komm-postgres-data/` has the messages, `uploads/` the files and `keys/` the identity of the server.
- **Move to another machine:** stop the server, and copy these three folders into the data folder of the new machine before you install. It needs no
  new code.
- **Remove it on Linux:** `sudo ./uninstall.sh`. Your data stays, unless you add `--purge`.
- **Memory:** the server itself uses up to 512 MB, plus the database and voice. For more, set `_JAVA_OPTIONS=-Xmx1g` for the service, or
  `JAVA_TOOL_OPTIONS` with Docker.

### Update from 0.0.15 or older

Newer versions need Java 25. With Docker there is nothing to do.

**Windows:** install Java 25 with "Set JAVA_HOME" ticked. Then run `kommserver install-service`, `kommserver restart` and `kommserver update`.

**Linux:**

```bash
sudo apt install openjdk-25-jre-headless
J=$(ls -d /usr/lib/jvm/java-25-openjdk-* | head -1)
sudo sed -i "s|^export JAVA_HOME=.*|export JAVA_HOME='$J'|" /usr/local/bin/kommserver
sudo kommserver install-service && sudo kommserver restart && sudo kommserver update
```

## If something goes wrong

- **The code is rejected:** it has a typo or was used before. Get the code from the app again and run `kommserver install-service --code <code>`. With
  Docker, set `KOMM_SETUP_TOKEN` and run `docker compose up -d`.
- **The hub cannot be reached:** the server tries again by itself.
- **Docker shows `unhealthy`:** usually one of the two above. Look at the logs.
- **Friends connect but hear nothing:** ports 7881 TCP and 7882 UDP are closed, or the server gives out the wrong address. Look for
  `[SFU] Advertising` in the log, and set `KOMM_NODE_IP` to your public IP if it is wrong.

## A domain or a proxy

You need neither. For a **domain**, enter it as the **Public Address** in the app and point its DNS at your machine.

A **proxy** must pass the traffic on as it is, because the app checks the certificate of the server. An HTTP proxy, or the one of Cloudflare, does not work.
Use the same port numbers, run the proxy on another machine, and set the Public Address to the proxy. With nginx:

```nginx
stream {
    server { listen 8090;      proxy_pass 10.0.0.5:8090; }
    server { listen 7881;      proxy_pass 10.0.0.5:7881; }
    server { listen 7882 udp;  proxy_pass 10.0.0.5:7882; }
}
```

## The parts of Komm

| Part | What | Who runs it |
|---|---|---|
| [komm](https://github.com/B077AS/komm) | The desktop app | Everyone |
| **komm-server** | The server of a community: channels, messages, voice and files | Who hosts a community |
| [komm-hub](https://github.com/B077AS/komm-hub) | Accounts, friends, direct messages and the list of servers | [kommvoice.com](https://kommvoice.com), so you don't have to |

On its first start the server gets a certificate from the hub. To join, the app connects directly to your server and proves who it is with a key
that it has just registered at the hub. Your server asks the hub to confirm it.

## Build it yourself

You need JDK 25 and Maven.

```bash
mvn spring-boot:run                                    # run it, with a hub on localhost:8085
mvn clean package -DskipTests                          # the server jar
mvn -f launcher/pom.xml clean package                  # the kommserver command
mvn clean package -DskipTests -Pjpack                  # the install folder, in target/jpack/
docker build -f docker/Dockerfile -t komm-server .     # the image, after the server jar
```

To try everything on one machine, run [komm-hub](https://github.com/B077AS/komm-hub) too and create a server in the app.

| Setting | Default | What |
|---|---|---|
| `KOMM_DATA_DIR` | `./data` | The data folder |
| `KOMM_SETUP_TOKEN` | the file `setup-token.txt` | The code for the first start |
| `KOMM_NODE_IP` | from the hub | The address for voice |
| `api.url`, `websocket.url` | `localhost:8085` | The hub |
| `spring.servlet.multipart.max-file-size` | `50MB` | The largest file in a chat |

Publishing a GitHub release builds the installers, the update files and the Docker image.

## License

[MIT](LICENSE)
