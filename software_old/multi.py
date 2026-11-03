import asyncio
import contextlib
import websockets

# pyinstaller miatt!!!
import websockets.client
import websockets.server
# !!!!!!!!!!!!!!!!!!!!!!!

from bleak import BleakClient, BleakScanner
from datetime import datetime


# A C kódban megadott 0x1523 (Service) és 0x1524 (Characteristic) alapján:
UART_SERVICE_UUID = "00001523-0000-1000-8000-00805f9b34fb"
UART_RX_CHAR_UUID = "00001524-0000-1000-8000-00805f9b34fb" # Ha van irás is
UART_TX_CHAR_UUID = "00001524-0000-1000-8000-00805f9b34fb" # Erről olvassa a notificationöket
file_path = ""

async def connect_to_device(lock: asyncio.Lock, name_or_address: str, notify_uuid: str, queue: asyncio.Queue):
    """
    Scan and connect to a device then print notifications for 10 seconds before
    disconnecting.

    Args:
        lock:
            The same lock must be passed to all calls to this function.
        name_or_address:
            The Bluetooth address/UUID of the device to connect to.
        notify_uuid:
            The UUID of a characteristic that supports notifications.
    """
    print(f"starting {name_or_address} task")
   
    try:
        async with contextlib.AsyncExitStack() as stack:

            # Trying to establish a connection to two devices at the same time
            # can cause errors, so use a lock to avoid this.
            async with lock:
                print(f"scanning for {name_or_address}")

                device = await BleakScanner.find_device_by_address(name_or_address,9999)

                print(f"stopped scanning for {name_or_address}")

                if device is None:
                    print(f"{name_or_address} not found")
                    return

                client = BleakClient(device)

                print(f"connecting to {name_or_address}")

                await stack.enter_async_context(client)

                print(f"connected to {name_or_address}")

                # This will be called immediately before client.__aexit__ when
                # the stack context manager exits.
                stack.callback(print, f"disconnecting in contextlib {name_or_address}")

            # The lock is released here. The device is still connected and the
            # Bluetooth adapter is now free to scan and connect another device
            # without disconnecting this one.

            async def callback(_, pack):
                data = pack[1:9]

                string_data = "data,"
                string_data += name_or_address + ","
                
                # Ha a firmware-ből nem megfelelő betű jönne, a MAC cím alapján különválasztjuk:
                side = chr(pack[0])
                # Ha mindkettő ugyanazt küldi, felülbírálhatod a MAC alapján:
                side = 'L' if name_or_address == 'DC:DA:D0:17:83:42' else 'R'

                string_data += side + ","
                
                vals = [0, 0, 0, 0]
                vals[0] = int(data[0]) | (int(data[1]) << 8)
                vals[1] = int(data[2]) | (int(data[3]) << 8)
                vals[2] = int(data[4]) | (int(data[5]) << 8)
                vals[3] = int(data[6]) | (int(data[7]) << 8)
                
                string_data += f"{vals[0]},{vals[1]},{vals[2]},{vals[3]},"
                
                current_time = datetime.now()
                string_data += f"{current_time.hour}:{current_time.minute}:{current_time.second}:{int(current_time.microsecond/1000)}"
                
                print(f"{string_data}")
                
                try:
                    await queue.put(string_data)
                except:
                    pass

            await client.start_notify(notify_uuid, callback)
            await asyncio.sleep(5000.0)
            await client.stop_notify(notify_uuid)

        # The stack context manager exits here, triggering disconnection.

        print(f"disconnected from {name_or_address}")

    except Exception as e:
        print(f"error with {name_or_address} ", e)

async def run_ws_server(queue):

    async def ws_connected(websocket):
        print('ws connected')

        while True:
            try:
                data = await queue.get()
                await websocket.send(data)
            except:
                pass

    async with websockets.serve(ws_connected, "localhost", 8765):
        print('ws server started')

        # while (1):
        await asyncio.sleep(1000)



async def main():
    lock = asyncio.Lock()
    queue = asyncio.Queue(maxsize=0)

    current_time = datetime.now()
    print(int(current_time.microsecond/1000))

    global file_path
    file_path = "save_files/"
    file_path += str(current_time.year) + "-"
    file_path += str(current_time.month) + "-"
    file_path += str(current_time.day) + "-"
    file_path += str(current_time.hour) + "-"
    file_path += str(current_time.minute)
    file_path += ".txt"
    print(file_path)
    file = open(file_path, 'w')
    file.write("time," + str(current_time.year) + ":" + str(current_time.month) + ":" + str(current_time.day) + ":" + str(current_time.hour) + ":" + str(current_time.minute) + "\n")
    file.close()

    client_task1 = connect_to_device(lock, 'DC:DA:D0:17:83:42', UART_TX_CHAR_UUID, queue)
    client_task2 = connect_to_device(lock, 'D2:FB:02:F9:F9:1F', UART_TX_CHAR_UUID, queue)
    consumer_task = run_ws_server(queue)

    try:
        await asyncio.gather(client_task1, client_task2, consumer_task)
    except Exception as e:
        print(e)

if __name__ == "__main__":
    print('asyncio.run')
    asyncio.run(
        main()
    )
