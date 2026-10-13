import asyncio
import contextlib
import websockets

# pyinstaller miatt!!!
import websockets.client
import websockets.server
# !!!!!!!!!!!!!!!!!!!!!!!

from bleak import BleakClient, BleakScanner
from datetime import datetime


UART_SERVICE_UUID = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
UART_RX_CHAR_UUID = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
UART_TX_CHAR_UUID = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"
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
                    string_data += name_or_address + ",";
                    string_data += chr(pack[0]) + ","
                    
                    vals = [0,0,0,0]
                    vals[0] = int(data[0]) | (int(data[1]) << 8)
                    vals[1] = int(data[2]) | (int(data[3]) << 8)
                    vals[2] = int(data[4]) | (int(data[5]) << 8)
                    vals[3] = int(data[6]) | (int(data[7]) << 8)
                    
                    string_data += str(vals[0]) + ","
                    string_data += str(vals[1]) + ","
                    string_data += str(vals[2]) + ","
                    string_data += str(vals[3]) + ","
                    
                    current_time = datetime.now()
                    string_data += str(current_time.hour) + ":" + str(current_time.minute) + ":" + str(current_time.second) + ":" + str(int(current_time.microsecond/1000))
                    
                    print(f"{string_data}");
                    file = open(file_path, 'a')
                    file.write(f"{string_data}" + "\n")
                    file.close()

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

    client_task1 = connect_to_device(lock, '9C:95:6E:45:F4:26', UART_TX_CHAR_UUID, queue)
    client_task2 = connect_to_device(lock, '9C:95:6E:45:D5:C0', UART_TX_CHAR_UUID, queue)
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
