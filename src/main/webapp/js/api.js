async function api(method, url, body, contentType = 'application/json', responseType = 'json', headers = {}) {
    const options = {method: method, headers: {...headers}};
    const token = sessionStorage.getItem('token');
    if (token) {
        options.headers.Authorization = 'Bearer ' + token;
    }
    if (body !== undefined) {
        options.headers['Content-Type'] = contentType;
        options.body = contentType === 'application/json' ? JSON.stringify(body) : body;
    }
    let resp;
    try {
        resp = await fetch('api' + url, options);
    } catch (e) {
        throw apiError(0, ['сервер недоступен']);
    }
    if (resp.status === 401 && token && !url.startsWith('/auth/login')) {
        logout();
        throw apiError(401, ['сеанс завершён, войдите снова']);
    }
    if (resp.status === 204) {
        return null;
    }
    const text = await resp.text();
    if (resp.ok && responseType === 'text') {
        return text;
    }
    let data = null;
    try {
        data = JSON.parse(text);
    } catch (e) {
    }
    if (!resp.ok) {
        throw apiError(resp.status, data && data.errors ? data.errors : ['ошибка ' + resp.status]);
    }
    return data;
}

function apiError(status, errors) {
    const err = new Error(errors.join('; '));
    err.status = status;
    err.errors = errors;
    return err;
}

function esc(value) {
    if (value === null || value === undefined) {
        return '';
    }
    return String(value)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function showMessage(text) {
    document.getElementById('message').textContent = text;
}

function showError(e) {
    showMessage(e.errors ? e.errors.join('; ') : e.message);
}
