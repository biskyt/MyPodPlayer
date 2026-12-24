LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE := labmp3
LOCAL_SRC_FILES := mp3.c
LOCAL_CFLAGS := -O3
include $(BUILD_SHARED_LIBRARY)
