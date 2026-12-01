#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <libusb.h>

int main(void)
{
    const char *s = getenv("TERMUX_USB_FD");

    if (!s) {
        fprintf(stderr, "TERMUX_USB_FD is missing\n");
        return 1;
    }

    int fd = atoi(s);
    libusb_context *ctx = NULL;
    libusb_device_handle *dev = NULL;

    int r = libusb_set_option(
        NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);

    if (r != LIBUSB_SUCCESS) {
        fprintf(stderr, "USB option: %s\n", libusb_error_name(r));
        return 1;
    }

    r = libusb_init(&ctx);
    if (r != LIBUSB_SUCCESS) {
        fprintf(stderr, "libusb_init: %s\n", libusb_error_name(r));
        return 1;
    }

    r = libusb_wrap_sys_device(ctx, (intptr_t)fd, &dev);
    if (r != LIBUSB_SUCCESS) {
        fprintf(stderr, "USB descriptor: %s\n", libusb_error_name(r));
        libusb_exit(ctx);
        return 1;
    }

    printf("Listening on endpoint 0x81. Press some keys...\n");
    fflush(stdout);

    unsigned char buf[32];

    while (1) {
        int transferred = 0;

        r = libusb_interrupt_transfer(
            dev, 0x81, buf, sizeof(buf), &transferred, 1000);

        if (r == LIBUSB_ERROR_TIMEOUT)
            continue;

        if (r != LIBUSB_SUCCESS) {
            fprintf(stderr, "Transfer: %s\n", libusb_error_name(r));
            break;
        }

        for (int i = 0; i + 3 < transferred; i += 4) {
            unsigned char length = buf[i + 3] & 0x03;
            unsigned char port = buf[i + 3] >> 4;

            if (length == 0)
                continue;

            printf("RAW: %02X %02X %02X %02X | port %u MIDI:",
                   buf[i], buf[i+1], buf[i+2], buf[i+3], port);

            for (int j = 0; j < length; j++)
                printf(" %02X", buf[i+j]);

            printf("\n");
            fflush(stdout);
        }
    }

    libusb_close(dev);
    libusb_exit(ctx);
    return 0;
}
