#pragma once
#include <stddef.h>
#include <stdint.h>
typedef struct os_log_s *os_log_t;
typedef uint8_t os_log_type_t;
#define OS_LOG_TYPE_DEFAULT 0
#define OS_LOG_TYPE_INFO 1
#define OS_LOG_TYPE_DEBUG 2
#define OS_LOG_TYPE_ERROR 16
#define OS_LOG_TYPE_FAULT 17
os_log_t _os_log_create(void *dso, const char *subsystem, const char *category);
void _os_log_internal(void *dso, os_log_t log, os_log_type_t type, const char *message, ...);
