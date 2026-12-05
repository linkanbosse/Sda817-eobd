# Sda817-eobd

Android-app för OBD2/EOBD-diagnostik över K-line (ISO 9141-2, ISO 14230/KWP2000) med Galletto 1260 (FTDI FT232) via USB OTG.
Målbil: Citroën Berlingo 2.0 HDi 2004/2005. Gränssnittet ska vara på svenska. Endast standarddiagnostik (SAE J1979) – ingen
ECU-flash och inga tillverkarspecifika PSA-kommandon. Galletto 1260 är **inte** en ELM327: inga AT-kommandon används.

## Plan / status

| Steg | Innehåll | Status |
|------|----------|--------|
| 1 | `:core` – Transport, ramar, checksumma, init (fast/slow), PID/DTC-avkodning, FakeTransport (simulerad ECU), enhetstester | **Klart (endast simulerat)** |
| 2 | `:app` – UsbTransport (usb-serial-for-android, VID/PID, DTR/RTS, latency timer 1 ms), ObdService på egen tråd | Skrivet, **ej kompilerat** |
| 3 | Compose-UI: anslutningstest, PID-stöd, livedata, felkoder, VIN, rålogg-export, CSV-logg | Skrivet, **ej kompilerat** (UI i `MainActivity`) |

Inget har testats mot en riktig bil eller riktig Galletto-kabel. Vid fel: skicka råloggen (TX/RX hex med tidsstämplar).

## Arkitektur (`core/src/main/kotlin/se/eobd/core`)

- `Transport` – lågnivå-I/O (baud, break, skriv, läs med timeout, purge, delay).
- `Frames` – KWP-ramar (`C2 33 F1 ...`), ISO 9141-ramar (`68 6A F1 ...`), StartCommunication `C1 33 F1 81 66`, checksumma.
- `KLineProtocol` – fast init (25 ms låg/25 ms hög, alternativt 0x00 @ 360 baud), 5-baud init mot 0x33 med keybytes,
  ekofiltrering, checksummekontroll, negativa svar (7F, 78 = vänta), P1–P4/W-timing, PID-stöd, livedata, DTC (03/07/04), VIN (09 02).
- `Obd` – PID-avkodning och felkodsavkodning.
- `FakeTransport` – simulerad ECU med virtuell tid, används i testerna.

## Bygga och testa

```
gradle :core:test
gradle :app:assembleDebug   # Android SDK 34 krävs; appen är ännu inte kompilerad
```
(Kräver JDK 17. Gradle-wrapper ingår inte ännu.)
