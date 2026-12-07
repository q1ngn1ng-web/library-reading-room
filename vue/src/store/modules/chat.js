import { getChatRoomList, getChatRoomDetail, createChatRoom, updateChatRoomStatus,
  updateChatRoomChatStatus, deleteChatRoom, getChatRoomHistory } from '@/api/chatRoom'

const state = {
  chatRooms: [],
  currentRoom: null,
  messages: [],
  onlineUsers: []
}

const mutations = {
  SET_CHAT_ROOMS(state, rooms) {

    // 确保属性名称和值类型正确映射
    state.chatRooms = rooms.map(room => {
      // 映射 camelCase 到 snake_case
      const mappedRoom = {
        ...room,
        // 确保属性正确映射
        is_available: room.isAvailable !== undefined ? room.isAvailable : room.is_available,
        is_chat: room.isChat !== undefined ? room.isChat : room.is_chat,
      };

      // 检查字段值和转换
      let isAvailable;

      // 优先使用已映射的 is_available 字段
      if (typeof mappedRoom.is_available === 'string') {
        isAvailable = mappedRoom.is_available === 'true' || mappedRoom.is_available === '1';
      }
      // 如果是数字，1为true，0为false
      else if (typeof mappedRoom.is_available === 'number') {
        isAvailable = mappedRoom.is_available === 1;
      }
      // 如果已经是布尔值，直接使用
      else {
        isAvailable = !!mappedRoom.is_available;
      }

      return {
        ...mappedRoom,
        // 将is_available强制转换为布尔值
        is_available: isAvailable,
        // 为兼容旧代码保留status字段
        status: isAvailable
      };
    });

  },
  SET_CURRENT_ROOM(state, room) {
    if (room) {
      state.currentRoom = {
        ...room,
        status: room.isAvailable // 为兼容旧代码保留status字段
      }
    } else {
      state.currentRoom = null
    }
  },
  SET_MESSAGES(state, messages) {
    state.messages = messages
  },
  ADD_MESSAGE(state, message) {
    state.messages.push(message)
  },
  // 收到自己那条消息的广播回显：按位置替换掉"发送中"的占位
  REPLACE_MESSAGE(state, { index, message }) {
    state.messages.splice(index, 1, message)
  },
  // 服务端拒绝了消息：把"发送中"的占位移除
  REMOVE_MESSAGE(state, index) {
    state.messages.splice(index, 1)
  },
  SET_ONLINE_USERS(state, users) {
    state.onlineUsers = users
  }
}

const actions = {
  // 获取所有聊天室
  async fetchChatRooms({ commit }) {
    try {
      const res = await getChatRoomList()

      if (res.code === '0') {

        commit('SET_CHAT_ROOMS', res.data)
        return res.data
      }
      return []
    } catch (error) {
      return []
    }
  },

  // 获取单个聊天室信息
  async fetchChatRoom({ commit }, roomId) {
    try {
      const res = await getChatRoomDetail(roomId)
      if (res.code === '0') {
        commit('SET_CURRENT_ROOM', res.data)
        return res.data
      }
      return null
    } catch (error) {
      return null
    }
  },

  // 创建聊天室
  async createChatRoom(_, roomData) {
    try {
      const res = await createChatRoom(roomData)
      return res
    } catch (error) {
      return { code: '-1', msg: '创建聊天室失败' }
    }
  },

  // 更新聊天室开放状态
  async updateRoomAvailability(_, { roomId, isAvailable }) {
    try {
      const res = await updateChatRoomStatus(roomId, isAvailable)
      return res
    } catch (error) {
      return { code: '-1', msg: '更新聊天室状态失败' }
    }
  },

  // 更新聊天室禁言状态
  async updateRoomChatStatus(_, { roomId, isChat }) {
    try {
      const res = await updateChatRoomChatStatus(roomId, isChat)
      return res
    } catch (error) {
      return { code: '-1', msg: '更新聊天室禁言状态失败' }
    }
  },

  // 删除聊天室
  async deleteChatRoom(_, roomId) {
    try {
      const res = await deleteChatRoom(roomId)
      return res
    } catch (error) {
      return { code: '-1', msg: '删除聊天室失败' }
    }
  },

  // 接收新消息
  receiveMessage({ commit }, message) {
    commit('ADD_MESSAGE', message)
  },
  replaceMessage({ commit }, payload) {
    commit('REPLACE_MESSAGE', payload)
  },
  removeMessage({ commit }, index) {
    commit('REMOVE_MESSAGE', index)
  },

  // 更新在线用户列表
  updateOnlineUsers({ commit }, users) {
    commit('SET_ONLINE_USERS', users)
  },

  // 清除当前聊天室数据
  clearCurrentRoomData({ commit }) {
    commit('SET_CURRENT_ROOM', null)
    commit('SET_MESSAGES', [])
    commit('SET_ONLINE_USERS', [])
  },

  // 获取聊天室历史消息
  async fetchChatHistory({ commit }, roomId) {
    try {
      const res = await getChatRoomHistory(roomId, {
        limit: 20,  // 获取最近20条消息
        offset: 0   // 从最新的消息开始
      })
      if (res.code === '0') {
        commit('SET_MESSAGES', res.data)
        return res.data
      }
      return []
    } catch (error) {
      return []
    }
  }
}

const getters = {
  getChatRooms: state => state.chatRooms,
  getCurrentRoom: state => state.currentRoom,
  getMessages: state => state.messages,
  getOnlineUsers: state => state.onlineUsers
}

export default {
  namespaced: true,
  state,
  mutations,
  actions,
  getters
}