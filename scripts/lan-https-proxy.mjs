/**
 * EduRoom LAN HTTPS + WSS Gateway (cổng mặc định 5443 -> http://127.0.0.1:5173)
 * ----------------------------------------------------------------------------
 * Trình duyệt (Chrome/Edge/Safari) BẮT BUỘC HTTPS khi truy cập qua IP mạng nội bộ
 * (ví dụ https://10.10.0.112:5443) để cấp quyền Camera, Micro và Chia sẻ màn hình (WebRTC/Agora).
 *
 * Script thuần Node.js (không cần cài thêm npm package):
 * - Tự phát hiện mọi IPv4 LAN hiện tại và sinh chứng chỉ tự ký X.509v3 SAN trong .lan-cert/.
 * - Reverse-proxy toàn bộ HTTPS (giao diện + /api/*) và WSS (/ws/classroom + Vite HMR) về Vite (5173).
 */

import { execFileSync } from 'node:child_process'
import fs from 'node:fs'
import http from 'node:http'
import https from 'node:https'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const ROOT_DIR = path.resolve(__dirname, '..')
const CERT_DIR = path.join(ROOT_DIR, '.lan-cert')
const CERT_PATH = path.join(CERT_DIR, 'lan-cert.pem')
const KEY_PATH = path.join(CERT_DIR, 'lan-key.pem')
const META_PATH = path.join(CERT_DIR, 'ips.json')

const HTTPS_PORT = Number(process.env.LAN_HTTPS_PORT || 5443)
const TARGET_HOST = process.env.LAN_TARGET_HOST || '127.0.0.1'
const TARGET_PORT = Number(process.env.LAN_TARGET_PORT || 5173)

function getLanIps() {
  const nets = os.networkInterfaces()
  const ips = new Set(['127.0.0.1'])
  for (const list of Object.values(nets)) {
    if (!list) continue
    for (const info of list) {
      if (info.family === 'IPv4' && !info.internal && !info.address.startsWith('169.254.')) {
        ips.add(info.address)
      }
    }
  }
  return Array.from(ips).sort()
}

function ensureCertificate(ips) {
  fs.mkdirSync(CERT_DIR, { recursive: true })
  let needGenerate = !fs.existsSync(CERT_PATH) || !fs.existsSync(KEY_PATH)
  if (!needGenerate && fs.existsSync(META_PATH)) {
    try {
      const saved = JSON.parse(fs.readFileSync(META_PATH, 'utf8'))
      if (JSON.stringify(saved) !== JSON.stringify(ips)) {
        needGenerate = true
      }
    } catch {
      needGenerate = true
    }
  } else {
    needGenerate = true
  }

  if (!needGenerate) return

  const pyScript = `
import datetime, ipaddress, json, sys
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa

cert_path, key_path, ips_json = sys.argv[1], sys.argv[2], sys.argv[3]
ips = json.loads(ips_json)

key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
subject = issuer = x509.Name([
    x509.NameAttribute(NameOID.COMMON_NAME, u"EduRoom LAN HTTPS"),
    x509.NameAttribute(NameOID.ORGANIZATION_NAME, u"EduRoom Local Dev"),
])
san_entries = [x509.DNSName(u"localhost")]
for ip in ips:
    san_entries.append(x509.IPAddress(ipaddress.ip_address(ip)))

now = datetime.datetime.now(datetime.timezone.utc)
cert = (
    x509.CertificateBuilder()
    .subject_name(subject)
    .issuer_name(issuer)
    .public_key(key.public_key())
    .serial_number(x509.random_serial_number())
    .not_valid_before(now - datetime.timedelta(days=1))
    .not_valid_after(now + datetime.timedelta(days=825))
    .add_extension(x509.SubjectAlternativeName(san_entries), critical=False)
    .sign(key, hashes.SHA256())
)

with open(key_path, "wb") as f:
    f.write(key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.TraditionalOpenSSL,
        encryption_algorithm=serialization.NoEncryption(),
    ))
with open(cert_path, "wb") as f:
    f.write(cert.public_bytes(serialization.Encoding.PEM))
`

  execFileSync('python', ['-c', pyScript, CERT_PATH, KEY_PATH, JSON.stringify(ips)], {
    stdio: 'inherit',
  })
  fs.writeFileSync(META_PATH, JSON.stringify(ips, null, 2))
}

const ips = getLanIps()
ensureCertificate(ips)

const tlsOptions = {
  key: fs.readFileSync(KEY_PATH),
  cert: fs.readFileSync(CERT_PATH),
}

const server = https.createServer(tlsOptions, (clientReq, clientRes) => {
  const headers = {
    ...clientReq.headers,
    'x-forwarded-proto': 'https',
    'x-forwarded-host': clientReq.headers.host || '',
  }

  const proxyReq = http.request(
    {
      hostname: TARGET_HOST,
      port: TARGET_PORT,
      path: clientReq.url,
      method: clientReq.method,
      headers,
    },
    (proxyRes) => {
      clientRes.writeHead(proxyRes.statusCode || 502, proxyRes.headers)
      proxyRes.pipe(clientRes)
    },
  )

  proxyReq.on('error', (err) => {
    if (!clientRes.headersSent) {
      clientRes.writeHead(502, { 'Content-Type': 'text/plain; charset=utf-8' })
    }
    clientRes.end(`EduRoom LAN Proxy Error: ${err.message}`)
  })

  clientReq.pipe(proxyReq)
})

// Chuyển tiếp raw TCP cho mọi WebSocket Upgrade (/ws/classroom và Vite HMR)
server.on('upgrade', (req, clientSocket, head) => {
  const upstream = net.connect(TARGET_PORT, TARGET_HOST, () => {
    let rawHeaders = `${req.method} ${req.url} HTTP/${req.httpVersion}\r\n`
    for (let i = 0; i < req.rawHeaders.length; i += 2) {
      rawHeaders += `${req.rawHeaders[i]}: ${req.rawHeaders[i + 1]}\r\n`
    }
    rawHeaders += 'X-Forwarded-Proto: https\r\n\r\n'
    upstream.write(rawHeaders)
    if (head && head.length > 0) {
      upstream.write(head)
    }
    clientSocket.pipe(upstream).pipe(clientSocket)
  })

  const cleanup = () => {
    clientSocket.destroy()
    upstream.destroy()
  }
  upstream.on('error', cleanup)
  clientSocket.on('error', cleanup)
})

server.listen(HTTPS_PORT, '0.0.0.0', () => {
  console.log(`\n[EduRoom LAN HTTPS] Đang lắng nghe trên cổng ${HTTPS_PORT} -> http://${TARGET_HOST}:${TARGET_PORT}`)
  for (const ip of ips) {
    if (ip === '127.0.0.1') continue
    console.log(`  ➜ Mạng nội bộ (Đầy đủ Camera/Mic/Share màn hình): https://${ip}:${HTTPS_PORT}/`)
    console.log(`  ➜ Mạng nội bộ (HTTP thường):                       http://${ip}:${TARGET_PORT}/`)
  }
})
