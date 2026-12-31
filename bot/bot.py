import os
import base64
import random
import asyncio
import logging
import datetime
from mcrcon import MCRcon
import botpy
from botpy.message import GroupMessage
from luck_data import JIXIONG, YI_LIST, JI_LIST

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")

RCON_HOST = os.getenv("RCON_HOST", "a7.ntol.cc")
RCON_PORT = int(os.getenv("RCON_PORT", "45872"))
RCON_PASSWORD = os.getenv("RCON_PASSWORD", "")
GROUP_OPENID = os.getenv("GROUP_OPENID", "")

def rcon_cmd(cmd: str) -> str:
    if not RCON_PASSWORD:
        return "ERR:NO_RCON_PASSWORD"
    try:
        with MCRcon(RCON_HOST, RCON_PASSWORD, port=RCON_PORT) as mcr:
            resp = mcr.command(cmd)
            return (resp or "").strip()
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
        asyncio.create_task(self.poll_game_messages())

    async def reply_at(self, message: GroupMessage, text: str):
        openid = getattr(message.author, "member_openid", None) or getattr(message.author, "id", "")
        md = f'<qqbot-at-user id="{openid}" /> {text}'
        try:
            await self.api.post_group_message(
                group_openid=message.group_openid,
                msg_type=2,
                markdown={"content": md},
                msg_id=message.id,
            )
        except Exception as e:
            logging.warning("markdown reply failed: %s", e)
            try:
                await message.reply(content=text)
            except Exception as e2:
                logging.warning("reply failed: %s", e2)

    async def poll_game_messages(self):
        while True:
            try:
                group_id = getattr(self, "group_openid", "") or GROUP_OPENID
                if group_id:
                    for _ in range(5):
                        resp = await asyncio.to_thread(rcon_cmd, "qqbridge poll")
                        if not resp or resp in ("NONE", "ERR:RCON") or not resp.startswith("MSG:"):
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
