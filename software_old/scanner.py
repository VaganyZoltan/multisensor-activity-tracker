import asyncio
from bleak import BleakScanner

seen_macs = set()

def detection_callback(device, advertisement_data):
    # Csak akkor írjuk ki, ha még nem láttuk ezt a címet ebben a menetben
    if device.address not in seen_macs:
        seen_macs.add(device.address)
        dev_name = device.name or advertisement_data.local_name or "Ismeretlen nev"
        print(f"[TALÁLAT] MAC: {device.address} | Név: {dev_name} | RSSI: {advertisement_data.rssi} dBm")

async def main():
    print("=== BLE kereső indítása... (Leállítás: Ctrl + C) ===")
    print("Dugdosd be a lapkákat sorban az USB-C kábelre!\n")
    
    scanner = BleakScanner(detection_callback=detection_callback)
    await scanner.start()
    
    try:
        while True:
            await asyncio.sleep(1)
    except asyncio.CancelledError:
        pass
    finally:
        await scanner.stop()

if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        print("\nKeresés leállítva.")
        