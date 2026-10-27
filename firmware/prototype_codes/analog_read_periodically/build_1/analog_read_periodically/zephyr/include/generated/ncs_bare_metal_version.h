#ifndef _NCS_BARE_METAL_VERSION_H_
#define _NCS_BARE_METAL_VERSION_H_

/* The template values come from cmake/modules/version.cmake
 * BUILD_VERSION related template values will be 'git describe',
 * alternatively user defined BUILD_VERSION.
 */

/* #undef ZEPHYR_VERSION_CODE */
/* #undef ZEPHYR_VERSION */

#define NCS_BARE_METALVERSION                   
#define NCS_BARE_METAL_VERSION_NUMBER           0x10000
#define NCS_BARE_METAL_VERSION_MAJOR            1
#define NCS_BARE_METAL_VERSION_MINOR            0
#define NCS_BARE_METAL_PATCHLEVEL               0
#define NCS_BARE_METAL_TWEAK                    
#define NCS_BARE_METAL_VERSION_STRING           "1.0.0"
#define NCS_BARE_METAL_VERSION_EXTENDED_STRING  ""
#define NCS_BARE_METAL_VERSION_TWEAK_STRING     ""

#define NCS_BARE_METAL_BUILD_VERSION v1.0.0


#endif /* _NCS_BARE_METAL_VERSION_H_ */
