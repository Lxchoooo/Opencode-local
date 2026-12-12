"""Exercises the actual C PTY library on the host, without Android claims."""
import ctypes as c, os, pathlib, select, sys, tempfile, time, unittest
lib=c.CDLL(sys.argv.pop(1))
lib.oc_spawn.argtypes=[c.c_char_p,c.c_char_p,c.c_char_p,c.c_int,c.c_char_p,c.c_int,c.c_int,c.c_int,c.POINTER(c.c_int)]
class PtyTests(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.fd=c.c_int()
  args=b'/bin/sh\0';env=b'PATH=/usr/bin:/bin\0TERM=xterm\0'
  self.pid=lib.oc_spawn(b'/bin/sh',self.tmp.name.encode(),args,len(args),env,len(env),80,24,c.byref(self.fd))
  self.assertGreater(self.pid,0)
 def tearDown(self):
  lib.oc_signal(self.pid,9)
  status=c.c_int()
  until=time.monotonic()+2
  while lib.oc_wait(self.pid,c.byref(status))==0 and time.monotonic()<until:time.sleep(.01)
  lib.oc_close(self.fd);self.tmp.cleanup()
 def write(self,s):
  b=s.encode();self.assertEqual(lib.oc_write(self.fd,b,len(b)),len(b))
 def read_until(self,needle):
  out=b'';until=time.monotonic()+5
  while needle not in out and time.monotonic()<until:
   if select.select([self.fd.value],[],[],.1)[0]:
    buf=c.create_string_buffer(8192);n=lib.oc_read(self.fd,buf,len(buf))
    if n>0:out+=buf.raw[:n]
  self.assertIn(needle,out);return out
 def test_real_tty_resize_stdout_stderr_and_file(self):
  self.assertEqual(lib.oc_resize(self.fd,100,35),0)
  self.write("test -t 0 && test -t 1 && stty size; printf 'real-data' > file; cat file; printf 'ERROR-MARKER\\n' >&2\n")
  out=self.read_until(b'ERROR-MARKER\r\n');self.assertIn(b'35 100',out)
  self.assertEqual(pathlib.Path(self.tmp.name,'file').read_text(),'real-data')
 def test_ctrl_c_cancels_foreground_and_shell_survives(self):
  self.write('sleep 30\n');time.sleep(.2);self.write('\x03');self.write("printf 'SURVIVED\\n'\n")
  self.read_until(b'SURVIVED\r\n')
 def test_signal_reaches_foreground_job(self):
  self.write('sleep 30\n');time.sleep(.2)
  self.assertEqual(lib.oc_signal_foreground(self.fd,15),0)
  self.write("printf 'JOB_CANCELLED\\n'\n")
  self.read_until(b'JOB_CANCELLED\r\n')
 def test_exit_status_and_exec_failure(self):
  self.write('exit 7\n');status=c.c_int();until=time.monotonic()+5
  while lib.oc_wait(self.pid,c.byref(status))==0 and time.monotonic()<until:time.sleep(.01)
  self.assertTrue(os.WIFEXITED(status.value));self.assertEqual(os.WEXITSTATUS(status.value),7)
  fd=c.c_int();args=b'/missing\0';env=b'PATH=/bin\0'
  self.assertLess(lib.oc_spawn(b'/missing',self.tmp.name.encode(),args,len(args),env,len(env),80,24,c.byref(fd)),0)
if __name__=='__main__':unittest.main(verbosity=2)
