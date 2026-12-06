LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)

LOCAL_MODULE    := rtb
LOCAL_SRC_FILES := \
	bitBoard.cpp material.cpp moveGen.cpp position.cpp rtb-probe.cpp tbprobe.cpp \
	RtbProbe.cpp

ifeq ($(TARGET_ARCH_ABI),armeabi-v7a)
  # LOCAL_ARM_NEON := false
endif

LOCAL_CFLAGS    := --std=c++11 -DNDEBUG -Wall

LOCAL_LDFLAGS += -Wl,-z,max-page-size=16384

include $(BUILD_SHARED_LIBRARY)
