import os
import socket
import struct
import base64
import random
import asyncio
import logging
import datetime
import botpy
from botpy.message import GroupMessage
from luck_data import JIXIONG, YI_LIST, JI_LIST

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s", force=True)
logging.getLogger("botpy").setLevel(logging.INFO)

RCON_HOST = os.getenv("RCON_HOST", "a7.ntol.cc")
RCON_PORT = int(os.getenv("RCON_PORT", "45872"))
RCON_PASSWORD = os.getenv("RCON_PASSWORD", "")
GROUP_OPENID = os.getenv("GROUP_OPENID", "")

def _pack_packet(req_id: int, pkt_type: int, payload: str) -> bytes:
    data = payload.encode("utf-8") + b"\x00\x00"
    return struct.pack("<iii", len(data) + 8, req_id, pkt_type) + data

def _recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = b""
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("rcon closed")
        buf += chunk
    return buf

def _read_packet(sock: socket.socket):
    length = struct.unpack("<i", _recv_exact(sock, 4))[0]
    body = _recv_exact(sock, length)
    req_id, pkt_type = struct.unpack("<ii", body[:8])
    payload = body[8:].rstrip(b"\x00").decode("utf-8", errors="replace")
    return req_id, pkt_type, payload

def rcon_cmd(cmd: str) -> str:
    if not RCON_PASSWORD:
        return "ERR:NO_RCON_PASSWORD"
    try:
        with socket.create_connection((RCON_HOST, RCON_PORT), timeout=5) as sock:
            sock.settimeout(5)
            sock.sendall(_pack_packet(1, 3, RCON_PASSWORD))
            req_id, _, _ = _read_packet(sock)
            if req_id == -1:
                logging.warning("RCON auth failed")
                return "ERR:RCON_AUTH"
            sock.sendall(_pack_packet(2, 2, cmd))
            _, _, payload = _read_packet(sock)
            return (payload or "").strip()
    except Exception as e:
        logging.warning("RCON error: %s", e)
        return "ERR:RCON"

def b64(s: str) -> str:
    return base64.b64encode(s.encode("utf-8")).decode("ascii")

def get_luck(openid: str) -> str:
    day = datetime.date.today().isoformat()
    rng = random.Random(f"{openid}:{day}")
    jx = rng.choice(JIXIONG)
    yi = rng.sample(YI_LIST, 3)
    ji = rng.sample(JI_LIST, 3)
    return f"今日运势：{jx}\n宜：{'、'.join(yi)}\n忌：{'、'.join(ji)}"

MENU_TEXT = (
    "【服务器机器人】功能菜单\n"
    "1. 绑定账号（绑定 验证码）\n"
    "2. 解除绑定（解绑）\n"
    "3. 我的信息（我的信息）\n"
    "4. 今日运势（运势）\n"
    "5. 群服互通（互通 文本）\n"
    "发送数字或对应中文指令即可触发。"
)

class QQClient(botpy.Client):
    async def on_ready(self):
        logging.info("Bot ready")
        if not getattr(self, "poll_started", False):
            self.poll_started = True
            asyncio.create_task(self.poll_game_messages())

    async def reply_at(self, message: GroupMessage, text: str):
        try:
            await self.api.post_group_message(
                group_openid=message.group_openid,
                msg_type=0,
                content=text,
                msg_id=message.id,
            )
        except Exception as e:
            logging.warning("reply failed: %s", e)
            try:
                await message.reply(content=text)
            except Exception as e2:
                logging.warning("fallback reply failed: %s", e2)

    async def on_group_at_message_create(self, message: GroupMessage):
        await self.handle_group_message(message)

    async def on_group_message_create(self, message: GroupMessage):
        await self.handle_group_message(message)

    async def handle_group_message(self, message: GroupMessage):
        content = (message.content or "").strip()
        openid = getattr(message.author, "member_openid", None) or getattr(message.author, "id", "")
        role = getattr(message.author, "member_role", "member")
        group_id = getattr(message, "group_openid", "") or ""
        if group_id:
            self.group_openid = group_id
        logging.info("收到群消息 openid=%s role=%s group=%s content=%r",
                     (openid[:8] if openid else ""), role, group_id, content)

        if not getattr(self, "poll_started", False):
            self.poll_started = True
            asyncio.create_task(self.poll_game_messages())

        if not content or content in ("菜单", "帮助", "help", "?"):
            await self.reply_at(message, MENU_TEXT)
            return

        parts = content.split(maxsplit=1)
        cmd = parts[0]
        arg = parts[1].strip() if len(parts) > 1 else ""

        if cmd == "1":
            if not arg:
                await self.reply_at(message, "请发送：绑定 验证码")
                return
            cmd, arg = "绑定", arg
        elif cmd == "2":
            cmd = "解绑"
        elif cmd == "3":
            cmd = "我的信息"
        elif cmd == "4":
            cmd = "运势"
        elif cmd == "5":
            if not arg:
                await self.reply_at(message, "请发送：互通 文本")
                return
            cmd = "互通"

        if cmd == "绑定":
            if not arg:
                await self.reply_at(message, "无效的验证码，请检查是否输入错误或已过期")
                return
            resp = await asyncio.to_thread(rcon_cmd, f"qqbridge bind {openid} {arg}")
            if resp.startswith("OK:"):
                await self.reply_at(message, f"绑定 {resp[3:]} 成功，你可以进入服务器了")
            elif resp == "ERR:ALREADY":
                await self.reply_at(message, "绑定失败，你已经绑定过账号了")
            elif resp == "ERR:INVALID":
                await self.reply_at(message, "无效的验证码，请检查是否输入错误或已过期")
            else:
                await self.reply_at(message, "绑定失败，请稍后再试")

        elif cmd == "解绑":
            target = b64(arg) if arg else "-"
            resp = await asyncio.to_thread(rcon_cmd, f"qqbridge unbind {openid} {target}")
            if resp.startswith("OK:"):
                await self.reply_at(message, f"解绑 {resp[3:]} 成功")
            elif resp == "ERR:NOT_BOUND":
                await self.reply_at(message, "解绑失败，你还没有绑定账号")
            elif resp == "ERR:MISMATCH":
                await self.reply_at(message, "解绑失败，你只能解绑自己绑定的账号")
            else:
                await self.reply_at(message, "解绑失败，请稍后再试")

        elif cmd in ("我的信息", "信息"):
            resp = await asyncio.to_thread(rcon_cmd, f"qqbridge info {openid}")
            if resp.startswith("OK:"):
                data = resp[3:].split("|")
                if len(data) >= 3:
                    await self.reply_at(message, f"玩家：{data[0]}\n金币：{data[1]}\n在线时长：{data[2]} 分钟")
                else:
                    await self.reply_at(message, resp[3:])
            elif resp == "ERR:NOT_BOUND":
                await self.reply_at(message, "你还没有绑定账号")
            else:
                await self.reply_at(message, "查询失败，请稍后再试")

        elif cmd in ("运势", "今日运势"):
            await self.reply_at(message, get_luck(openid))

        elif cmd == "互通":
            if not arg:
                await self.reply_at(message, "发送失败：内容不能为空")
                return
            if len(arg) > 120:
                arg = arg[:120]
            resp = await asyncio.to_thread(rcon_cmd, f"qqbridge say {openid} {b64(arg)}")
            if resp == "OK":
                await self.reply_at(message, "发送成功")
            elif resp == "ERR:NOT_BOUND":
                await self.reply_at(message, "发送失败，请绑定")
            elif resp == "ERR:RATE":
                await self.reply_at(message, "发送失败：发言过快，请稍后再试")
            else:
                await self.reply_at(message, "发送失败：服务器未响应")

        else:
            await self.reply_at(message, f"未知指令\n{MENU_TEXT}")

    async def poll_game_messages(self):
        while True:
            try:
                group_id = getattr(self, "group_openid", "") or GROUP_OPENID
                if group_id:
                    for _ in range(5):
                        resp = await asyncio.to_thread(rcon_cmd, "qqbridge poll")
                        if not resp or resp in ("NONE", "ERR:RCON", "ERR:RCON_AUTH") or not resp.startswith("MSG:"):
                            break
                        raw = resp[4:].strip()
                        try:
                            text = base64.b64decode(raw).decode("utf-8")
                        except Exception:
                            continue
                        if text:
                            try:
                                await self.api.post_group_message(
                                    group_openid=group_id,
                                    msg_type=0,
                                    content=text[:200],
                                )
                            except Exception as e:
                                logging.warning("push to group failed: %s", e)
            except Exception as e:
                logging.warning("poll error: %s", e)
            await asyncio.sleep(3)

if __name__ == "__main__":
    appid = os.getenv("QQ_APPID", "")
    secret = os.getenv("QQ_SECRET", "")
    intents = botpy.Intents(public_messages=True)
    client = QQClient(intents=intents)
    client.run(appid=appid, secret=secret)
