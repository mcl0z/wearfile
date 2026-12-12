# Include only inside the HTTPS server block. Trailing slash strips the public prefix.
location ^~ /wearfile/baidu/ {
    proxy_pass http://127.0.0.1:8765/;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-Proto https;
    proxy_connect_timeout 5s;
    proxy_read_timeout 25s;
    proxy_send_timeout 15s;
    client_max_body_size 4k;
    client_body_timeout 10s;
    proxy_buffering off;
    proxy_cache off;
    access_log off;
    add_header Cache-Control "no-store" always;
    add_header X-Content-Type-Options nosniff always;
}
