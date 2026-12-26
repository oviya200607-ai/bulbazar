# Arduino UNO Q Deployment Guide (`iTantra-EDGE` · `10.42.0.1:8082`)

The Android communication backend runs as an **independent service on port `8082`**, leaving all existing UNO Q services untouched:
- Port `80` (`sos_server.py`) — unchanged
- Port `8080` (`server_snapshots.py`) — unchanged (reads live data from port `8082` via API/widget)
- Port `8081` (`ustreamer`) — unchanged
- Port `8083` (`audio_server.py`) — unchanged
- Port `8085` (`itantra_operator.py`) — unchanged

## 1. Copy Files to `/home/arduino/itantra-edge/`
```bash
scp uno-q-hub/hub_sqlite_api.py arduino@10.42.0.1:/home/arduino/itantra-edge/hub_sqlite_api.py
scp uno-q-hub/dashboard_live_widget.js arduino@10.42.0.1:/home/arduino/itantra-edge/dashboard/static/dashboard_live_widget.js
```

## 2. Back Up Storage Before Starting
```bash
ssh arduino@10.42.0.1
mkdir -p /home/arduino/itantra-edge/backup_$(date +%Y%m%d_%H%M%S)
cp -a /home/arduino/itantra-edge/storage /home/arduino/itantra-edge/backup_$(date +%Y%m%d_%H%M%S)/ 2>/dev/null || true
```

## 3. Run Independent Systemd Service on Port `8082`
Create `/etc/systemd/system/itantra-hub-api.service`:
```ini
[Unit]
Description=iTantra Edge Android Bidirectional Hub API (Port 8082)
After=network.target

[Service]
Type=simple
User=arduino
WorkingDirectory=/home/arduino/itantra-edge
Environment=ITANTRA_HUB_HOST=0.0.0.0
Environment=ITANTRA_HUB_PORT=8082
Environment=ITANTRA_STORAGE_DIR=/home/arduino/itantra-edge/storage
Environment=ITANTRA_RESCUER_TOKEN=ITANTRA-RESCUE-2026
ExecStart=/usr/bin/python3 /home/arduino/itantra-edge/hub_sqlite_api.py
Restart=always
RestartSec=2

[Install]
WantedBy=multi-user.target
```
Enable and start **only** this new service:
```bash
sudo systemctl daemon-reload
sudo systemctl enable --now itantra-hub-api
sudo systemctl status itantra-hub-api
```

## 4. Verify Port `8082` Backend
```bash
ss -tulnp | grep 8082
curl -s http://10.42.0.1:8082/api/status
curl -s http://10.42.0.1:8082/api/dashboard/snapshot
```

## 5. Dashboard Integration (Port `8080` → Port `8082`)
Include `<script src="/static/dashboard_live_widget.js"></script>` inside the existing dashboard UI HTML served on `http://10.42.0.1:8080/` (or proxy/fetch `http://127.0.0.1:8082/api/dashboard/snapshot` and `http://127.0.0.1:8082/api/events`). CORS headers are enabled on port `8082`.
