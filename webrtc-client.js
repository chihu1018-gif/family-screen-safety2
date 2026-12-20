(function (global) {
  const DEFAULT_ICE = {
    iceServers: [
      { urls: 'stun:stun.l.google.com:19302' },
      { urls: 'stun:stun1.l.google.com:19302' },
    ],
  };

  class WebRTCClient {
    constructor(socket, options = {}) {
      this.socket = socket;
      this.pc = null;
      this.onTrack = options.onTrack || null;
      this.onStateChange = options.onStateChange || null;
    }

    createPeer(targetId, deviceId) {
      this.close();
      const pc = new RTCPeerConnection(DEFAULT_ICE);
      this.pc = pc;

      pc.onicecandidate = (event) => {
        if (event.candidate) {
          this.socket.emit('signal:ice', {
            targetId,
            deviceId,
            candidate: event.candidate,
          });
        }
      };

      pc.ontrack = (event) => {
        if (this.onTrack) {
          const stream = event.streams && event.streams[0] ? event.streams[0] : new MediaStream([event.track]);
          this.onTrack(stream);
        }
      };

      pc.onconnectionstatechange = () => {
        if (this.onStateChange) this.onStateChange(pc.connectionState);
      };

      return pc;
    }

    async sendOffer(stream, targetId, deviceId) {
      const pc = this.createPeer(targetId, deviceId);
      stream.getTracks().forEach((track) => pc.addTrack(track, stream));
      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      this.socket.emit('signal:offer', {
        targetId,
        deviceId,
        sdp: pc.localDescription,
      });
    }

    async handleOffer(sdp, fromId, deviceId) {
      const pc = this.createPeer(fromId, deviceId);
      await pc.setRemoteDescription(new RTCSessionDescription(sdp));
      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);
      this.socket.emit('signal:answer', {
        targetId: fromId,
        deviceId,
        sdp: pc.localDescription,
      });
    }

    async handleAnswer(sdp) {
      if (!this.pc) return;
      await this.pc.setRemoteDescription(new RTCSessionDescription(sdp));
    }

    async handleIce(candidate) {
      if (!this.pc || !candidate) return;
      try {
        await this.pc.addIceCandidate(new RTCIceCandidate(candidate));
      } catch (err) {
        console.warn('ICE candidate error:', err);
      }
    }

    close() {
      if (this.pc) {
        try {
          this.pc.close();
        } catch (_) {}
        this.pc = null;
      }
    }
  }

  global.WebRTCClient = WebRTCClient;
})(window);
