/* 内网穿透 Web 控制台前端 */
(function () {
    'use strict';

    const $ = (sel, root) => (root || document).querySelector(sel);
    const $$ = (sel, root) => Array.from((root || document).querySelectorAll(sel));

    async function api(path, options) {
        options = options || {};
        if (!options.headers) options.headers = {};
        if (options.body && !options.headers['Content-Type']) {
            options.headers['Content-Type'] = 'application/json';
            options.body = JSON.stringify(options.body);
        }
        options.credentials = 'same-origin';
        const r = await fetch(path, options);
        if (r.status === 401) { location.href = '/login.html'; throw new Error('not auth'); }
        const j = await r.json();
        if (!j.ok) throw new Error(j.error || 'request failed');
        return j.data;
    }

    function el(tag, attrs, children) {
        const e = document.createElement(tag);
        if (attrs) for (const k in attrs) {
            if (k === 'class') e.className = attrs[k];
            else if (k === 'text') e.textContent = attrs[k];
            else if (k.startsWith('on')) e.addEventListener(k.substring(2), attrs[k]);
            else e.setAttribute(k, attrs[k]);
        }
        if (children) children.forEach(c => e.appendChild(c));
        return e;
    }

    async function loadClients() {
        const tbody = $('#clients-table tbody');
        tbody.innerHTML = '';
        const clients = await api('/api/clients');
        if (!clients.length) {
            tbody.appendChild(el('tr', {}, [el('td', {class: 'empty', colspan: 3, text: '暂无在线客户端'})]));
            return;
        }
        clients.forEach(c => {
            tbody.appendChild(el('tr', {}, [
                el('td', {text: c.name}),
                el('td', {text: c.address}),
                el('td', {class: 'actions'})
            ]));
        });
    }

    async function loadTunnels() {
        const tbody = $('#tunnels-table tbody');
        tbody.innerHTML = '';
        const tunnels = await api('/api/tunnels');
        if (!tunnels.length) {
            tbody.appendChild(el('tr', {}, [el('td', {class: 'empty', colspan: 7, text: '暂无隧道，点击右上角创建'})]));
            return;
        }
        tunnels.forEach(t => {
            const actions = el('td', {class: 'actions'}, [
                el('button', {class: 'ghost', text: '编辑', onclick: () => openModal(t)}),
                el('button', {class: 'danger', text: '删除', onclick: () => removeTunnel(t)})
            ]);
            tbody.appendChild(el('tr', {}, [
                el('td', {text: t.name}),
                el('td', {text: t.client}),
                el('td', {}, [el('span', {class: 'badge' + (t.protocol === 'udp' ? ' udp' : ''), text: t.protocol.toUpperCase()})]),
                el('td', {text: (t.localHost || '127.0.0.1') + ':' + t.localPort}),
                el('td', {text: String(t.remotePort)}),
                el('td', {text: t.description || ''}),
                actions
            ]));
        });
    }

    async function refreshAll() {
        try {
            await loadClients();
            await loadTunnels();
            const stat = await api('/api/status');
            $('#stat-clients').textContent = stat.clients;
            $('#stat-tunnels').textContent = stat.tunnels;
        } catch (e) { /* 401 handled by api */ }
    }

    async function openModal(existing) {
        const mask = $('#modal-mask');
        const form = $('#tunnel-form');
        const errEl = $('#modal-error');
        errEl.textContent = '';
        form.reset();
        $('#modal-title').textContent = existing ? '编辑隧道' : '新建隧道';

        // 加载客户端列表
        const select = form.querySelector('select[name="client"]');
        select.innerHTML = '';
        select.appendChild(el('option', {value: '', text: '加载中…'}));

        try {
            const clients = await api('/api/clients');
            const tunnels = await api('/api/tunnels');
            select.innerHTML = '';
            const known = new Set();
            clients.forEach(c => {
                known.add(c.name);
                select.appendChild(el('option', {value: c.name, text: c.name}));
            });
            tunnels.forEach(t => { if (!known.has(t.client)) {
                known.add(t.client);
                select.appendChild(el('option', {value: t.client, text: t.client + ' (离线)'}));
            }});
            if (known.size === 0) {
                select.appendChild(el('option', {value: '', text: '(暂无客户端，请先启动客户端)'}));
            }

            if (existing) {
                form.elements['id'].value = existing.id;
                form.elements['name'].value = existing.name;
                if (known.has(existing.client)) form.elements['client'].value = existing.client;
                form.elements['protocol'].value = existing.protocol;
                form.elements['localHost'].value = existing.localHost || '127.0.0.1';
                form.elements['localPort'].value = existing.localPort;
                form.elements['remotePort'].value = existing.remotePort;
                form.elements['description'].value = existing.description || '';
            }
        } catch (err) {
            errEl.textContent = '加载失败：' + err.message;
        }
        mask.hidden = false;
    }

    function closeModal() {
        $('#modal-mask').hidden = true;
    }

    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape' && !$('#modal-mask').hidden) closeModal();
    });

    async function submitTunnel(e) {
        e.preventDefault();
        const form = e.target;
        const fd = new FormData(form);
        const body = {
            name: fd.get('name'),
            client: fd.get('client'),
            protocol: fd.get('protocol'),
            localHost: fd.get('localHost'),
            localPort: parseInt(fd.get('localPort'), 10),
            remotePort: parseInt(fd.get('remotePort'), 10),
            description: fd.get('description') || ''
        };
        const id = fd.get('id');
        const errEl = $('#modal-error');
        errEl.textContent = '';
        try {
            if (id) {
                await api('/api/tunnels/' + id, {method: 'PUT', body});
            } else {
                await api('/api/tunnels', {method: 'POST', body});
            }
            closeModal();
            refreshAll();
        } catch (err) {
            errEl.textContent = err.message;
        }
    }

    async function removeTunnel(t) {
        if (!confirm('确认删除隧道「' + t.name + '」？')) return;
        try {
            await api('/api/tunnels/' + t.id, {method: 'DELETE'});
            refreshAll();
        } catch (err) {
            alert('删除失败：' + err.message);
        }
    }

    document.addEventListener('DOMContentLoaded', () => {
        if (location.pathname.endsWith('/login.html') || location.pathname === '/login.html' || location.pathname === '/login') {
            // login 页面自己处理
            return;
        }
        $('#add-tunnel').addEventListener('click', () => openModal(null));
        $('#refresh-clients').addEventListener('click', refreshAll);
        $('#tunnel-form').addEventListener('submit', submitTunnel);
        $('#modal-cancel').addEventListener('click', closeModal);
        $('#modal-mask').addEventListener('click', (e) => {
            if (e.target.id === 'modal-mask') closeModal();
        });
        $('#logout').addEventListener('click', async () => {
            try { await api('/api/logout', {method: 'POST'}); } finally { location.href = '/login.html'; }
        });
        // 登录用户信息（简单从 cookie 推测）
        $('#user').textContent = '已登录';
        refreshAll();
        setInterval(refreshAll, 5000);
    });
})();