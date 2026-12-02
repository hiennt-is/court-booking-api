#!/usr/bin/env bash
# One-time setup of a fresh Amazon Linux 2023 EC2 instance. Run as root:
#   sudo bash deploy/scripts/setup-ec2.sh
# Installs Docker + Compose, adds 2 GB swap (t3.micro has only 1 GB RAM), and installs a
# systemd timer that renews the HTTPS certificate. Safe to run again.
set -euo pipefail

APP_DIR=/home/ec2-user/court-booking-api

echo "==> Docker and git"
dnf install -y docker git
systemctl enable --now docker
usermod -aG docker ec2-user          # ec2-user can run docker without sudo (after re-login)

echo "==> Docker Compose plugin"
mkdir -p /usr/local/lib/docker/cli-plugins
curl -fsSL "https://github.com/docker/compose/releases/latest/download/docker-compose-linux-$(uname -m)" \
    -o /usr/local/lib/docker/cli-plugins/docker-compose
chmod +x /usr/local/lib/docker/cli-plugins/docker-compose
docker compose version

echo "==> 2 GB swap"
if ! swapon --show | grep -q /swapfile; then
    fallocate -l 2G /swapfile
    chmod 600 /swapfile
    mkswap /swapfile
    swapon /swapfile
    grep -q '^/swapfile ' /etc/fstab || echo '/swapfile swap swap defaults 0 0' >> /etc/fstab
fi

echo "==> Certificate renewal timer (twice a day; certbot only renews when < 30 days remain)"
cat > /etc/systemd/system/certbot-renew.service <<EOF
[Unit]
Description=Renew Let's Encrypt certificate and reload nginx
Requires=docker.service
After=docker.service

[Service]
Type=oneshot
User=ec2-user
WorkingDirectory=${APP_DIR}/deploy
ExecStart=/usr/bin/docker compose -f docker-compose.prod.yml run --rm certbot renew --webroot -w /var/www/certbot --quiet
ExecStartPost=/usr/bin/docker compose -f docker-compose.prod.yml exec -T nginx nginx -s reload
EOF

cat > /etc/systemd/system/certbot-renew.timer <<'EOF'
[Unit]
Description=Renew Let's Encrypt certificate twice a day

[Timer]
OnCalendar=*-*-* 03,15:00:00
RandomizedDelaySec=1h
Persistent=true

[Install]
WantedBy=timers.target
EOF

systemctl daemon-reload
systemctl enable --now certbot-renew.timer

echo "==> Done. Log out and back in (or run 'newgrp docker') so ec2-user can use docker."
