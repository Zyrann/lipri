import asyncio
import random
import unittest

from send_jitter import deadline, delayed_pipe


class JitterTest(unittest.TestCase):
    def test_deadlines_stay_fifo_and_within_eighty_ms_of_arrival(self):
        rng = random.Random(8)
        now = previous = 0.0
        for _ in range(10000):
            now += rng.random() * 0.05
            due = deadline(now, previous, rng.randint(0, 80))
            self.assertGreaterEqual(due, previous)
            self.assertGreaterEqual(due, now)
            self.assertLessEqual(due, now + 0.080 + 1e-9)
            previous = due

    def test_transport_preserves_every_byte_in_order(self):
        class Writer:
            def __init__(self):
                self.data = bytearray()
            def write(self, data):
                self.data.extend(data)
            async def drain(self):
                await asyncio.sleep(0)

        async def check():
            reader = asyncio.StreamReader()
            writer = Writer()
            recorded = []
            transfer = asyncio.create_task(delayed_pipe(reader, writer, random.Random(8), 80,
                lambda size, sampled, measured: recorded.append((size, sampled, measured))))
            chunks = [b"\x00\xfffirst", bytes(range(256)), b"last\x00"]
            for chunk in chunks:
                reader.feed_data(chunk)
                await asyncio.sleep(0.01)
            reader.feed_eof()
            await transfer
            self.assertEqual(b"".join(chunks), bytes(writer.data))
            self.assertEqual(sum(map(len, chunks)), sum(row[0] for row in recorded))
            self.assertTrue(all(0 <= row[1] <= 80 for row in recorded))
        asyncio.run(check())


if __name__ == "__main__":
    unittest.main()
