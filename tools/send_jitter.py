"""Local TCP send-jitter harness. Bytes and their order are preserved; server replies are forwarded immediately."""
import argparse
import asyncio
import csv
import random
import time


def deadline(now, previous, sampled_ms):
    """Each arrival receives a 0..max delay, with FIFO delivery and no accumulating queue latency."""
    return max(previous, now + sampled_ms / 1000)


async def delayed_pipe(reader, writer, rng, maximum_ms, record):
    queue = asyncio.Queue()

    async def receive():
        previous = 0.0
        while data := await reader.read(65536):
            received = time.monotonic()
            sampled = rng.randint(0, maximum_ms)
            previous = deadline(received, previous, sampled)
            await queue.put((previous, received, sampled, data))
        await queue.put(None)

    async def deliver():
        while (entry := await queue.get()) is not None:
            due, received, sampled, data = entry
            await asyncio.sleep(max(0, due - time.monotonic()))
            writer.write(data)
            await writer.drain()
            record(len(data), sampled, (time.monotonic() - received) * 1000)

    tasks = [asyncio.create_task(receive()), asyncio.create_task(deliver())]
    try:
        await asyncio.gather(*tasks)
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)


async def immediate_pipe(reader, writer):
    while data := await reader.read(65536):
        writer.write(data)
        await writer.drain()


async def serve(args):
    with open(args.log, "x", newline="", encoding="utf-8") as log:
        rows = csv.writer(log)
        rows.writerow(["epoch_ms", "connection", "bytes", "sampled_delay_ms", "measured_delay_ms"])
        connection = 0

        async def accept(client_reader, client_writer):
            nonlocal connection
            connection += 1
            number = connection
            tasks = []
            server_writer = None
            count = 0
            max_measured = 0.0

            def record(size, sampled, measured):
                nonlocal count, max_measured
                count += 1
                max_measured = max(max_measured, measured)
                rows.writerow([round(time.time() * 1000), number, size, sampled, round(measured, 3)])
                log.flush()

            try:
                server_reader, server_writer = await asyncio.open_connection("127.0.0.1", args.target_port)
                tasks = [asyncio.create_task(delayed_pipe(client_reader, server_writer,
                    random.Random(args.seed + number), args.max_delay_ms, record)),
                    asyncio.create_task(immediate_pipe(server_reader, client_writer))]
                await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
            except (OSError, asyncio.CancelledError) as error:
                print(f"Connection {number}: {type(error).__name__}: {error}", flush=True)
            finally:
                for task in tasks:
                    task.cancel()
                await asyncio.gather(*tasks, return_exceptions=True)
                for writer in (client_writer, server_writer):
                    if writer is not None:
                        writer.close()
                        try:
                            await writer.wait_closed()
                        except OSError:
                            pass
                print(f"Connection {number}: {count} outgoing chunks; largest measured delay {max_measured:.3f} ms", flush=True)

        server = await asyncio.start_server(accept, "127.0.0.1", args.listen_port)
        print(f"Send jitter: 127.0.0.1:{args.listen_port} -> 127.0.0.1:{args.target_port}; "
              f"sampled delays 0..{args.max_delay_ms} ms; seed {args.seed}; log {args.log}", flush=True)
        async with server:
            await server.serve_forever()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--listen-port", type=int, default=25566)
    parser.add_argument("--target-port", type=int, default=25565)
    parser.add_argument("--max-delay-ms", type=int, default=80)
    parser.add_argument("--seed", type=int, default=8)
    parser.add_argument("--log", required=True)
    args = parser.parse_args()
    if not 0 <= args.max_delay_ms <= 80 or not all(1 <= p <= 65535 for p in (args.listen_port, args.target_port)):
        parser.error("ports must be 1..65535 and send jitter 0..80 ms")
    if args.listen_port == args.target_port:
        parser.error("listen and target ports must differ")
    try:
        asyncio.run(serve(args))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
