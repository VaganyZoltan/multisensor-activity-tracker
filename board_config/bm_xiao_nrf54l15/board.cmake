#
# Modification to OpenOCD for nRF54L15 (RRAM direct load)
#

include(${CMAKE_CURRENT_LIST_DIR}/sysbuild.cmake)

# Alapértelmezett letöltő eszköz (flasher) beállítása OpenOCD-re
board_set_flasher_ifnset(openocd)

# OpenOCD konfigurációs fájl megadása
board_runner_args(openocd "--config" "${BOARD_DIR}/support/openocd.cfg")

# Felülbíráljuk a Zephyr alapértelmezett "flash write_image erase" logikáját
# load_image és verify_image hívásokra az RRAM memóriához:
board_runner_args(openocd "--cmd-load" "load_image")
board_runner_args(openocd "--cmd-verify" "verify_image")

# OpenOCD Zephyr runner modul behúzása (most már a mi egyedi cmd paramétereinkkel fut le)
include(${ZEPHYR_BASE}/boards/common/openocd.board.cmake)
