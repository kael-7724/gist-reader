// Stands in front of the real website in tests: everything is the site's own code, except the answers that would need a paid AI model.
import http from "node:http";
const [port, target] = [Number(process.argv[2] || 8800), Number(process.argv[3] || 8799)];
const MEANINGS = { "unfamiliar": "不熟悉的", "language": "语言", "result": "结果", "breakthrough": "突破", "memory": "记忆", "dramatic": "戏剧性的", "equity": "股权" };
const canned = {
  "/api/translate": (b) => b.type === "sentence" ? { translation: "学习一门语言，很少是某一次重大突破的结果。更多时候，它来自每天重复的、小小的专注时刻。" }
    : b.type === "phrase" ? { translation: "每天重复" } : { translation: MEANINGS[b.text.toLowerCase()] ?? "（测试释义）", ...(b.text === "equity" ? { phrase: "private equity", phraseTranslation: "私募股权" } : {}) },
  "/api/translate/paragraph": () => ({ translation: "学习一门语言，很少是某一次重大突破的结果。更多时候，它来自每天重复的、小小的专注时刻。" }),
  "/api/ai/enrich": (b) => ({ id: b.id, similar: [{ word: "strange", translation: "陌生的" }], lookalike: [{ word: "familiar", translation: "熟悉的" }] }),
};
http.createServer((request, response) => {
  const chunks = [];
  request.on("data", (chunk) => chunks.push(chunk)).on("end", () => {
    const body = Buffer.concat(chunks), path = request.url.split("?")[0];
    if (request.method === "GET" && path === "/api/ai/connection") { response.writeHead(200, { "content-type": "application/json" }); response.end('{"connected":true,"endpoint":"https://api.deepseek.com/chat/completions","model":"deepseek-flash","thinkingMode":"disabled"}'); return; }
    if (request.method === "POST" && canned[path]) {
      setTimeout(() => { response.writeHead(200, { "content-type": "application/json" }); response.end(JSON.stringify(canned[path](JSON.parse(body)))); }, 350);
      return;
    }
    const inner = http.request({ host: "127.0.0.1", port: target, method: request.method, path: request.url, headers: { ...request.headers, host: `localhost:${target}` } }, (answer) => { response.writeHead(answer.statusCode, answer.headers); answer.pipe(response); });
    inner.on("error", () => { response.writeHead(502); response.end(); });
    inner.end(body);
  });
}).listen(port, () => console.log("proxy ready", port));
