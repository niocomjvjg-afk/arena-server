// ARENA — простой WebSocket relay-сервер для realtime мультиплеера.
//
// Архитектура специально максимально простая ("тонкий сервер"):
// сервер НЕ считает физику, урон и попадания сам — он только пересылает
// сообщения между игроками одной комнаты (relay). Каждый клиент сам
// авторитетно решает "я попал по такому-то на столько-то урона" и
// рассылает это как событие; получатели просто применяют полученный урон
// к своей копии игрока. Для казуальной игры с друзьями (не про киберспорт
// с защитой от читеров) это осознанный и оправданный компромисс: он
// на порядок проще полноценного authoritative-сервера и не требует
// пересчитывать всю игровую физику на сервере.
//
// Комнаты — просто общий "канал": один хост создаёт комнату по 4-значному
// коду (тот же код, что уже используется в лобби game.html), все остальные
// подключаются в неё же. Сервер хранит комнаты только в памяти (это ок,
// раз сервер планово может "спать"/перезапускаться — при обрыве все просто
// переподключаются и лобби собирается заново).

const http = require("http");
const { WebSocketServer } = require("ws");

const PORT = process.env.PORT || 3000;

// rooms: Map<code, Map<clientId, ws>>
const rooms = new Map();
// запоминаем, к какой комнате и под каким id принадлежит каждый сокет,
// чтобы корректно убрать игрока при отключении
const meta = new WeakMap();

function log(...args) {
  console.log(new Date().toISOString(), ...args);
}

function getRoom(code) {
  if (!rooms.has(code)) rooms.set(code, new Map());
  return rooms.get(code);
}

// рассылает сообщение всем в комнате, кроме отправителя (если excludeId указан)
function broadcast(code, dataStr, excludeId) {
  const room = rooms.get(code);
  if (!room) return;
  for (const [id, sock] of room) {
    if (id === excludeId) continue;
    if (sock.readyState === sock.OPEN) {
      try {
        sock.send(dataStr);
      } catch (e) {
        log("send failed", code, id, e.message);
      }
    }
  }
}

function removeFromRoom(ws) {
  const m = meta.get(ws);
  if (!m) return;
  const { code, id, name } = m;
  const room = rooms.get(code);
  if (room) {
    room.delete(id);
    if (room.size === 0) {
      rooms.delete(code);
      log("room emptied+removed", code);
    } else {
      // сообщаем оставшимся, что игрок вышел
      broadcast(code, JSON.stringify({ t: "leave", id, name }), null);
    }
  }
  meta.delete(ws);
}

const server = http.createServer((req, res) => {
  // простой HTTP-эндпоинт для healthcheck / пинг-сервиса (UptimeRobot и т.п.),
  // чтобы не спать на бесплатном плане хостинга
  if (req.url === "/" || req.url === "/health") {
    res.writeHead(200, { "Content-Type": "text/plain" });
    res.end("arena-server ok, rooms=" + rooms.size);
    return;
  }
  res.writeHead(404);
  res.end();
});

const wss = new WebSocketServer({ server });

wss.on("connection", (ws) => {
  ws.isAlive = true;
  ws.on("pong", () => {
    ws.isAlive = true;
  });

  ws.on("message", (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw);
    } catch (e) {
      return; // игнорируем мусор
    }

    // Первое сообщение от клиента всегда "hello" — присоединение к комнате.
    // { t:"hello", code:"1234", id:"u_ivan", name:"Ivan" }
    if (msg.t === "hello") {
      const code = String(msg.code || "").slice(0, 8);
      const id = String(msg.id || "").slice(0, 64);
      const name = String(msg.name || "").slice(0, 32);
      if (!code || !id) return;
      const room = getRoom(code);
      if (room.size >= 20) {
        // защищаем лимит игроков и на сервере тоже, не только в UI клиента
        try {
          ws.send(JSON.stringify({ t: "full" }));
        } catch (e) {}
        return;
      }
      room.set(id, ws);
      meta.set(ws, { code, id, name });
      log("join", code, id, name, "room size:", room.size);
      // подтверждаем самому подключившемуся
      try {
        ws.send(JSON.stringify({ t: "joined", code, id }));
      } catch (e) {}
      return;
    }

    // Все остальные типы сообщений (позиция игрока, выстрел, урон, старт игры,
    // события лобби и т.д.) сервер не разбирает по смыслу — просто добавляет
    // отправителя и пересылает всем остальным в той же комнате.
    const m = meta.get(ws);
    if (!m) return; // клиент прислал что-то до "hello" - игнор
    msg.from = m.id;
    broadcast(m.code, JSON.stringify(msg), m.id);
  });

  ws.on("close", () => removeFromRoom(ws));
  ws.on("error", () => removeFromRoom(ws));
});

// пинг раз в 30 сек, чтобы вычищать мёртвые соединения (например если телефон
// потерял сеть без нормального закрытия сокета)
setInterval(() => {
  wss.clients.forEach((ws) => {
    if (ws.isAlive === false) {
      removeFromRoom(ws);
      return ws.terminate();
    }
    ws.isAlive = false;
    try {
      ws.ping();
    } catch (e) {}
  });
}, 30000);

server.listen(PORT, () => {
  log("arena-server listening on port", PORT);
});
