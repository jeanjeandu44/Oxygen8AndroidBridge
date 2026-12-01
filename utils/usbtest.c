#include <stdio.h>
#include <stdint.h>
#include <libusb-1.0/libusb.h>

int main(int argc, char **argv) {
    libusb_context *ctx = NULL;
    libusb_device_handle *handle = NULL;
    struct libusb_device_descriptor desc;
    int fd;

    if (argc < 2 || sscanf(argv[1], "%d", &fd) != 1) {
        printf("Missing USB file descriptor\n");
        return 1;
    }

    libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);

    int r = libusb_init(&ctx);
    if (r < 0) {
        printf("libusb_init failed: %s\n", libusb_error_name(r));
        return 1;
    }

    r = libusb_wrap_sys_device(ctx, (intptr_t)fd, &handle);
    if (r < 0) {
        printf("USB open failed: %s\n", libusb_error_name(r));
        libusb_exit(ctx);
        return 1;
    }

    libusb_get_device_descriptor(
        libusb_get_device(handle), &desc
    );

    printf("USB connection successful!\n");
    printf("VID: %04x\n", desc.idVendor);
    printf("PID: %04x\n", desc.idProduct);

    libusb_close(handle);
    libusb_exit(ctx);
    return 0;
}
