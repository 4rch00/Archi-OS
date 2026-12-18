#ifndef NUVIO_USENET_BRIDGE_H
#define NUVIO_USENET_BRIDGE_H

// The Usenet engine library (NuvioUsenet.xcframework) exports this plain C API:
//   char *nuvio_usenet_start(char *bootstrap_json);
//   void  nuvio_usenet_stop(void);
//   void  nuvio_usenet_free(char *record);
// `NuvioUsenetBridge.swift` calls them through this bridging header.
#include "nuvio_usenet.h"

#endif
