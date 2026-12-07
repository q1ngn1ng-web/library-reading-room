/**
 * WebSocket 服务类 —— 聊天室连接、收发与重连。
 *
 * 身份由后端验签令牌后反查，这里只负责携带令牌；发送者身份字段（userId、昵称、头像）
 * 一律不由客户端提供，发出去也没有用。
 */

/** 客户端生成的消息标识：服务端原样回显，用来识别"这条是我发的"（匿名消息与管理员消息都适用） */
function generateClientId() {
  return Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10)
}

export default class WebSocketService {
  constructor(roomId, onMessage, onUserList) {
    this.roomId = roomId;
    this.onMessage = onMessage;
    this.onUserList = onUserList;
    this.onError = null;   // 连接级错误：建连失败、重连用尽
    this.onNotice = null;  // 服务端拒绝了某条消息（只发给发送者）
    this.onOpen = null;
    this.ws = null;
    this.reconnectAttempts = 0;
    this.maxReconnectAttempts = 5;
    this.reconnectTimer = null;
    this.heartbeatInterval = null;
    this.isManualClosed = false; // 区分手动关闭和异常断开
    this.isConnected = false;
  }

  connect() {
    if (this.isManualClosed) {
      return;
    }
    this.isConnected = false;

    // 优先使用环境变量；生产环境未配置时按当前页面地址同源推导（经 Nginx /api 反代）
    const baseURL = process.env.VUE_APP_WS_URL
      || (process.env.NODE_ENV === 'production'
        ? `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/api`
        : 'ws://localhost:9090');

    // 按当前路由选择角色令牌（身份由后端验签后反查，前端只负责携带）
    const isAdmin = window.location.pathname.startsWith('/admin');
    const token = localStorage.getItem(isAdmin ? 'admin-token' : 'user-token');
    if (!token) {
      console.warn('未找到登录令牌，无法建立 WebSocket 连接');
      if (typeof this.onError === 'function') {
        this.onError('未登录或登录已过期');
      }
      return;
    }

    const wsUrl = `${baseURL}/imserver/${this.roomId}?token=${encodeURIComponent(token)}`;
    try {
      this.ws = new WebSocket(wsUrl);

      this.ws.onopen = () => {
        this.reconnectAttempts = 0;
        this.isConnected = true;
        this.startHeartbeat();
        if (typeof this.onOpen === 'function') {
          this.onOpen();
        }
      };

      this.ws.onmessage = (event) => {
        let data;
        try {
          data = JSON.parse(event.data);
        } catch (error) {
          console.error('解析服务端消息失败:', error);
          return;
        }
        if (data.type === 'userList') {
          // 在线列表里服务端给的名字在 name 字段；补一个统一的 displayName 方便渲染
          const users = (data.users || []).map(user => ({
            ...user,
            displayName: user.displayName || user.name || user.nickname || user.username
          }));
          this.onUserList(users);
        } else if (data.type === 'message') {
          if (data.isAnonymous !== true && !data.displayName) {
            data.displayName = data.nickname || data.username || data.name;
          }
          this.onMessage(data);
        } else if (data.type === 'error') {
          // 服务端拒绝了一条消息（内容为空、超长、发送太快）：只发给发送者
          if (typeof this.onNotice === 'function') {
            this.onNotice(data.message || '消息发送失败');
          }
        }
      };

      this.ws.onclose = (event) => {
        this.stopHeartbeat();
        this.isConnected = false;
        // 正常关闭（1000）或手动关闭不重连
        if (!this.isManualClosed && (event.code !== 1000 || event.wasClean !== true)) {
          this.reconnect();
        }
      };

      this.ws.onerror = () => {
        this.isConnected = false;
        if (typeof this.onError === 'function') {
          this.onError('WebSocket 连接失败，请检查网络连接');
        }
      };
    } catch (e) {
      this.isConnected = false;
      if (typeof this.onError === 'function') {
        this.onError('WebSocket 连接失败: ' + e.message);
      }
      this.reconnect();
    }
  }

  /**
   * 断线重连：指数退避 1、2、4、8、16 秒，各加 0–1 秒的随机抖动，最多 5 次。
   * 抖动是为了避免服务重启后所有客户端在同一时刻以同一节奏重连。
   */
  reconnect() {
    if (this.isManualClosed) {
      return;
    }
    if (this.reconnectAttempts >= this.maxReconnectAttempts) {
      console.error('WebSocket 重连失败，已达到最大重试次数');
      if (typeof this.onError === 'function') {
        this.onError('连接服务器失败，请刷新页面重试');
      }
      return;
    }
    const delay = 1000 * Math.pow(2, this.reconnectAttempts) + Math.floor(Math.random() * 1000);
    this.reconnectAttempts++;
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this.connect();
    }, delay);
  }

  startHeartbeat() {
    this.heartbeatInterval = setInterval(() => {
      if (this.ws && this.ws.readyState === WebSocket.OPEN) {
        this.ws.send(JSON.stringify({ type: 'heartbeat' }));
      }
    }, 30000);
  }

  stopHeartbeat() {
    if (this.heartbeatInterval) {
      clearInterval(this.heartbeatInterval);
      this.heartbeatInterval = null;
    }
  }

  /**
   * 发送一条聊天消息。
   * @returns {string|null} 成功时返回这条消息的 clientId（用于识别自己的消息），连接不可用时返回 null
   */
  sendMessage(content, isAnonymous = false) {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      const clientId = generateClientId();
      this.ws.send(JSON.stringify({
        type: 'message',
        content: content,
        isAnonymous: isAnonymous,
        clientId: clientId
      }));
      return clientId;
    }
    return null;
  }

  disconnect() {
    this.isManualClosed = true;
    this.stopHeartbeat();
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    if (this.ws) {
      try {
        this.ws.close(1000, 'Normal closure');
      } catch (e) {
        console.error('关闭 WebSocket 时发生错误:', e);
      }
      this.ws = null;
    }
  }
}
