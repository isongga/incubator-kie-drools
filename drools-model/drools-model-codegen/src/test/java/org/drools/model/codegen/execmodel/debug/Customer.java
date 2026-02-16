package org.drools.model.codegen.execmodel.debug;

public class Customer {
    private int age;
    private String status;

    public Customer() {
    }

    public Customer(int age) {
        this.age = age;
    }

    public int getAge() {
        return age;
    }

    public void setAge(int age) {
        this.age = age;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    @Override
    public String toString() {
        return "Customer{age=" + age + ", status='" + status + "'}";
    }
}
