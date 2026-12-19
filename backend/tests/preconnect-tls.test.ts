import assert from "node:assert/strict";
import type { AddressInfo, Socket } from "node:net";
import { test, type TestContext } from "node:test";
import { createServer, setDefaultCACertificates, type TLSSocket } from "node:tls";
import { tlsConnector } from "../src/upstream/preconnect.js";
import { selfSignedCertificate } from "./self-signed-certificate.js";

const HOST = "localhost";

test("a connection is handed out only for a trusted certificate in the host's own name", async (t) => {
  const own = selfSignedCertificate(HOST);
  const otherName = selfSignedCertificate("elsewhere.test");
  const stranger = selfSignedCertificate(HOST);
  setDefaultCACertificates([own.cert, otherName.cert]);

  const socket = await tlsConnector(HOST, await listen(t, own))();
  assert.equal((socket as TLSSocket).authorized, true);
  assert.equal((socket as TLSSocket).servername, HOST);
  socket.destroy();

  for (const certificate of [otherName, stranger]) {
    await assert.rejects(tlsConnector(HOST, await listen(t, certificate))());
  }
});

async function listen(t: TestContext, certificate: Readonly<{ key: string; cert: string }>): Promise<number> {
  const sockets = new Set<Socket>();
  const server = createServer({ ...certificate });
  server.on("connection", (socket: Socket) => sockets.add(socket));
  // A refused handshake is also an error on this side, and it is the expected one here.
  server.on("tlsClientError", () => undefined);
  server.on("secureConnection", (socket) => socket.on("error", () => undefined));
  await new Promise<void>((resolve) => server.listen(0, HOST, resolve));
  t.after(() => {
    for (const socket of sockets) socket.destroy();
    return new Promise<void>((resolve) => server.close(() => resolve()));
  });
  return (server.address() as AddressInfo).port;
}
