This page defines the production architecture of the offline labeling station: its components, how they connect, how they are secured and who operates them.

## 1. Purpose

A labeling station is a Windows PC with a scale and a Zebra printer. It weighs products and prints labels without depending on the server. A central server holds the master data, publishes new versions and receives the records from every station.

## 2. Architecture decisions

| Decision | Reason |
|---|---|
| Each station works from its own local database | Labeling continues when the server is down or cannot be reached |
| The station always starts the connection to the server | A station PC needs no inbound firewall rule |
| Operator pages are published from the server. The kernel is updated by hand only | Page changes reach the stations with no visit and no restart, and nothing published on the server can change the kernel |
| Every release and data update is signed | A station uses only content signed for its environment |
| A release goes to one station first, then to all | Problems are found before they reach the other lines |
| A station always runs a stable version | A release that fails its checks never replaces the version in use |

## 3. Components

![Big picture](01-big-picture.png)

*Figure 1: Big picture (01-big-picture.png)*

| Component | Responsibility | Technology |
|---|---|---|
| Labeling portal | Web pages for office staff: master data, releases and station monitoring | Java, Spring Boot, on Kubernetes |
| Sync API | The only entry point for stations. Sends data and releases, and receives records and status | Part of the same server |
| Server database | Master data, station records and station status | Oracle |
| Station Kernel | The program installed on each PC. Runs the pages, stores data, talks to the scale and printer, and syncs with the server | Java, with its own runtime |
| Station module | The operator pages and label printing. Runs inside the kernel | Java and HTML, delivered as a signed release |
| Local database | The station's copy of the master data, and the records waiting to be sent | SQLite |

## 4. Connections

| From | To | Protocol | Access control |
|---|---|---|---|
| Office staff | Labeling portal | HTTPS, custom domain | Microsoft SSO |
| Station Kernel | Sync API | HTTPS | Entra ID, with a client id and secret for each station |
| Browser on the station | Station Kernel | HTTP inside the PC | Not reachable from the network |
| Scale | Station Kernel | COM port | Physical connection |
| Station Kernel | Printer | COM port, or network port 9100 | A network printer accepts only the stations that use it |

## 5. Data and synchronization

- The server owns the master data. Each station receives only the data for its own establishment, as one signed update that replaces the previous one.
- The station owns the records it creates. It keeps them in the local database until the server confirms that it received them.
- The station contacts the server every 10 seconds by default. After an interruption, it continues where it stopped.
- The server stores each record once, even when a station sends it twice. It reports an error when two different records have the same number.
- A replacement PC receives a new station id, so its numbers never repeat those of the old one.

## 6. Release process

![Release process](02-release-path.png)

*Figure 2: Release process (02-release-path.png)*

1. A publisher releases the new version to the first station from the labeling portal.
2. The automation team validates it there: security, thread locks and printed labels.
3. The automation team enables the release for all stations.
4. Each station, the first one included, verifies the signature, tests the new version next to the current one, and switches when nothing is printing.
5. If the new version has repeated errors in its first 5 minutes, the station returns to the previous version by itself.

## 7. Security architecture

![Security architecture](03-security.png)

*Figure 3: Security architecture (03-security.png)*

### Access

| Who | Sign-in | Access |
|---|---|---|
| Office staff | Microsoft SSO | Labeling portal, according to their role |
| Station | Its own client id and secret in Entra ID | Sync API, under its own station id only |
| Station admin | Local admin password | Setup, tare and establishment |
| Operator | No login. Basic Windows account | Operator pages and Support |

Publishing to the first station and enabling a release for all stations are separate roles. The portal records who published, rolled back or changed data, and when.

Leadership names the admin of each station. The admin password belongs to the station program and gives no Windows rights. To reset it, the admin reads a station code to IT, IT confirms that the caller is the named admin, and the portal gives a one-time reset code. The code works on that station only and expires after 15 minutes. The portal records each code it gives.

The Support page is open to operators by decision. It shows station data, never passwords or secrets, and can send commands to the printer.

### Signing keys

- Each environment has its own key pair. A station accepts only content signed for its environment.
- The private key is in a secret store that only the server can read, with an offline backup. It is never in the code repository.
- Each kernel also trusts a standby key, whose private part is kept offline. If the main key is lost or stolen, the server changes to the standby key with no station visit. A kernel update then removes the old key from each station.

### Station protection

- The kernel runs under a service account with rights only to its own folder and devices.
- Only that service account and Windows administrators can open the station folder. The disk is encrypted with BitLocker.
- The client secret is stored encrypted, and the admin password only as a salted hash.
- Release signatures are verified at download and again at each start. Unsigned code is never accepted.
- The PC runs only approved programs.

### Server protection

- The portal is protected against requests forged by other websites.
- Uploads and station records have size limits.
- Releases are stored in a secure folder that only the server can access.
- The server is reachable only by office staff and stations.
- A lost or stolen station is blocked by disabling its own credential, with no effect on the others.

## 8. Availability and recovery

| Event | Result |
|---|---|
| Server is down or cannot be reached | Stations keep labeling and send their records later |
| Server restarts | One server instance runs on Kubernetes, which restarts it. Station status is kept in Oracle |
| Server is lost | The database, releases and signing key are restored from backup |
| Station PC fails | It is replaced under a new station id. Records not yet sent are lost with the disk, so the portal alerts when a station stops syncing |
| Printing fails | The operator is alerted and can print again |

## 9. Responsibilities

| Team | Responsibility |
|---|---|
| IT | Installs stations and kernels, creates the first admin password, issues and renews certificates and station secrets, helps with password resets, and keeps the update schedule for Windows, Java and the kernel |
| Automation team | Validates each release on the first station, BitLocker included, enables it for all, and monitors the stations in the portal |
| Leadership | Names the admin of each station |
| Office staff | Maintain the master data and publish releases to the first station, according to their role |
