import json
from http.server import BaseHTTPRequestHandler

ACCOUNT = "9f3df0d1-c49e-4380-922c-17c33ce98754"
WEB_QUESTION = "Quel est le solde du compte " + ACCOUNT + " ?"
FOLLOW_UP = "Rappelle-moi le compte demandé."
REJECTED_QUESTION = "Simule une clé API invalide."
THOUGHT_SIGNATURE = "Zml4dHVyZS10aG91Z2h0LXNpZ25hdHVyZQ=="


class Providers(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def read_json(self):
        if self.headers.get("Transfer-Encoding", "").lower() != "chunked":
            return json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        body = bytearray()
        while True:
            length = int(self.rfile.readline().split(b";", 1)[0].strip(), 16)
            if length == 0:
                self.rfile.readline()
                return json.loads(body)
            body.extend(self.rfile.read(length))
            self.rfile.read(2)

    def do_POST(self):
        try:
            payload = self.read_json()
            if self.path == "/v1beta/models/fixture:generateContent":
                assert self.headers.get("x-goog-api-key") == "fixture", "Missing Gemini API key"
                data = self.gemini(payload)
                if data is None:
                    self.send_error(401, "Gemini fixture rejected the API key")
                    return
            elif self.path == "/botfixture/getUpdates":
                updates = []
                for index, (chat, text) in enumerate(self.server.messages, 1):
                    if payload['offset'] <= index:
                        updates.append({"update_id": index, "message": {
                            "chat": {"id": chat, "type": "private"}, "text": text}})
                data = {"ok": True, "result": updates}
            elif self.path == "/botfixture/sendMessage":
                self.server.sent.append(payload)
                data = {"ok": True, "result": {"message_id": 5}}
            else:
                raise AssertionError("Unexpected provider endpoint " + self.path)
            body = json.dumps(data).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except Exception as error:
            self.server.errors.append(str(error))
            self.send_error(500)

    def gemini(self, request):
        assert not request.get("generationConfig", {}).get("thinkingConfig", {}).get("includeThoughts"), \
            "Chat responses should not request reasoning summaries"
        messages = request["contents"]
        questions = [p["text"] for m in messages if m["role"] == "user"
                     for p in m["parts"] if "text" in p]
        question = questions[-1]
        answer = {"role": "model", "parts": []}
        if question == FOLLOW_UP:
            assert WEB_QUESTION in questions, "Web follow-up lost its conversation history"
            answer["parts"] = [{"text": ACCOUNT}]
        elif question == REJECTED_QUESTION:
            return None
        elif question == WEB_QUESTION:
            responses = [p["functionResponse"] for p in messages[-1]["parts"]
                         if "functionResponse" in p]
            if responses:
                calls = [p for m in messages if m["role"] == "model"
                         for p in m["parts"] if "functionCall" in p]
                assert calls[-1].get("thoughtSignature") == THOUGHT_SIGNATURE, \
                    "Gemini tool call lost its thought signature"
                assert responses[-1]["name"] == calls[-1]["functionCall"]["name"], \
                    "Gemini tool response does not match its function call"
                result = json.dumps(responses[-1]["response"], ensure_ascii=False)
                assert "Salma Idrissi" in result, "Missing customer in tool response: " + result
                assert ACCOUNT in result and "45200" in result, "Incorrect account result: " + result
                answer["parts"] = [{"text": "45 200 MAD, Salma Idrissi."}]
            else:
                suffix = "getAccount"
                functions = [f["name"] for t in request["tools"] for f in t["functionDeclarations"]]
                assert not any("submitCredit" in f or "creditStatus" in f for f in functions)
                name = next((n for n in functions if n.endswith(suffix)), None)
                assert name, f"Missing {suffix} among the tools: {functions}"
                args = {"id": ACCOUNT}
                answer["parts"] = [{"functionCall": {"name": name, "args": args},
                                    "thoughtSignature": THOUGHT_SIGNATURE}]
        else:
            raise AssertionError("Unexpected model question: " + question)
        return {"candidates": [{"content": answer, "finishReason": "STOP", "index": 0}],
                "modelVersion": "fixture",
                "usageMetadata": {"promptTokenCount": 20, "candidatesTokenCount": 10,
                                  "totalTokenCount": 30}}


if __name__ == "__main__":
    from v2 import main
    main()
